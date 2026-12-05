import 'dart:io';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

import 'companion_memory_flow_test.dart' show hostSnapshot, unknownHostSnapshot;

void main() {
  late Directory directory;
  late Database db;
  late CompanionMemoryStore store;
  late String archive;
  var nextId = 0;
  void open() {
    db = sqlite3.open('${directory.path}/history.sqlite');
    store = CompanionMemoryStore(db, nowMilliseconds: () => 1000, createId: () => 'id-${999 - nextId++}');
    archive = store.archive['id'] as String;
  }

  setUp(() {
    directory = Directory.systemTemp.createTempSync('host-delivery-');
    open();
  });
  tearDown(() {
    store.close();
    directory.deleteSync(recursive: true);
  });

  MemoryRow remember(String host, String request, int observedAt) => store.rememberHostChatDelivery(
    hostKey: host,
    instanceId: 'instance',
    sessionId: 'room',
    requestId: request,
    archiveId: archive,
    controlRevision: 0,
    historyAfterSeq: 0,
    observedAt: observedAt,
  );

  void settle(MemoryRow row) {
    store.importHostChatUsage(
      deliveryId: row['id'] as String,
      snapshot: hostSnapshot(row, [], gaps: ['no-call-observed']),
    );
  }

  for (final keepOne in [false, true]) {
    test('reconnect reads ${keepOne ? 'one old' : 'no'} pending root without visiting settled history', () {
      final wanted = [if (keepOne) remember('A', 'same', 1)];
      int pages() => db.status(StatusParameter.cacheHit).current + db.status(StatusParameter.cacheMiss).current;
      int readQueue() {
        final start = pages();
        final rows = store.pendingHostChatDeliveries('A');
        final reads = pages() - start;
        expect(rows, wanted);
        return reads;
      }

      final small = readQueue();
      for (var i = 0; i < 256; i++) {
        settle(remember('A', 'closed-$i', i + 2));
        remember('B', 'open-$i', i + 2);
      }
      expect(readQueue(), lessThanOrEqualTo(small + 12));
    });
  }

  test('reconnect keeps host, all open states, observation time and ID after cold open', () {
    final first = remember('A', 'first', 11);
    final running = remember('A', 'running', 10);
    final unknown = remember('A', 'unknown', 11);
    final other = remember('B', 'first', 11);
    store.importHostChatUsage(
      deliveryId: running['id'] as String,
      snapshot: hostSnapshot(running, [], state: 'running', revision: 4),
    );
    store.importHostChatUsage(deliveryId: unknown['id'] as String, snapshot: unknownHostSnapshot(unknown));
    final tied = [first['id'] as String, unknown['id'] as String]..sort();
    List<Object?> ids() => store.pendingHostChatDeliveries('A').map((row) => row['id']).toList();
    expect(ids(), [running['id'], ...tied]);
    expect(
      store.pendingHostChatDeliveries('A').map((row) => row['state']),
      containsAll(['pending', 'running', 'unknown']),
    );
    settle(running);
    store.close();
    open();
    expect(ids(), tied);
    expect(store.pendingHostChatDeliveries('B'), [other]);
  });
}
