import 'dart:io';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

void main() {
  test('organize can retain its turn when even a new call receipt exceeds the page limit', () {
    final directory = Directory.systemTemp.createTempSync('organize-capacity-');
    addTearDown(() => directory.deleteSync(recursive: true));
    final path = '${directory.path}/archive.sqlite';
    final start = DateTime.utc(2026, 11, 21, 1).millisecondsSinceEpoch;
    final database = sqlite3.open(path);
    final store = CompanionMemoryStore(database, nowMilliseconds: () => start);
    store.submitMessage(
      id: 'source', sessionId: store.lightSessionId, text: '渡口在旧楼东边。',
      saidAtUtc: start - Duration.millisecondsPerDay, offsetMinutes: 480,
    );
    MemoryRow? next(CompanionMemoryStore owner) =>
        owner.nextAgentMaintenance(kind: 'organize', offsetMinutes: 480, estimateTokens: (_) => 1);
    String begin(CompanionMemoryStore owner, MemoryRow claim) =>
        owner.beginAgentMaintenance(kind: 'organize', claimId: claim['id'] as String)['id'] as String;
    void charge(CompanionMemoryStore owner, String turn) {
      final id = owner.reserveAgentMaintenanceRequest(
        turnId: turn, provider: 'deepseek', model: 'deepseek-flash', inputTokens: 6, outputTokens: 6,
      )!;
      owner.markRequestSent(id);
      owner.recordUsage(id, {'input_uncached': 6, 'input_cache_read': 0, 'input_cache_write': 0, 'output_tokens': 6});
      owner.finishRequest(id, terminal: 'complete');
    }
    final claim = next(store)!;
    final turn = begin(store, claim);
    charge(store, turn);
    // Fill the call table with normal read receipts. The failing write and
    // its recovery metadata both need an additional page in this database.
    final pages = database.select('PRAGMA page_count').single.values.single as int;
    database.execute('PRAGMA max_page_count=$pages');
    var reachedLimit = false;
    for (var i = 0; i < 1000; i++) {
      try {
        store.applyAgentMemoryTool(
          turnId: turn, callId: 'provider-receipt-loading-only-$i', toolName: 'recall', input: {'query': '渡口'},
        );
      } on SqliteException catch (error) {
        expect(error.resultCode, SqlError.SQLITE_FULL);
        reachedLimit = true;
        break;
      }
    }
    expect(reachedLimit, isTrue);
    const diary = {'text': '今天提到了渡口的方向。', 'sources': ['source']};
    expect(
      () => store.applyAgentMemoryTool(
        turnId: turn, callId: 'provider-receipt-missing-diary-0001', toolName: 'diary', input: diary,
      ),
      throwsA(isA<SqliteException>().having((error) => error.resultCode, 'resultCode', SqlError.SQLITE_FULL)),
    );
    expect(store.cards(), isEmpty);
    store.finishAgentMaintenance(turnId: turn, complete: true);
    store.close();

    final cold = CompanionMemoryStore(sqlite3.open(path), nowMilliseconds: () => start + Duration.millisecondsPerDay);
    addTearDown(cold.close);
    final recovered = next(cold);
    expect(recovered?['id'], claim['id']);
    final sameTurn = begin(cold, recovered!);
    expect(sameTurn, turn);
    charge(cold, sameTurn);
    expect(cold.applyAgentMemoryTool(turnId: sameTurn, callId: 'next-day', toolName: 'diary', input: diary).applied, isTrue);
    cold.finishAgentMaintenance(turnId: sameTurn, complete: true);
    expect(cold.cards().single['text'], diary['text']);
    expect(cold.requests().map((row) => [row['terminal'], row['input_uncached']]), [
      ['complete', 6], ['complete', 6],
    ]);
  });
}
