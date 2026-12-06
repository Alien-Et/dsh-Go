import 'dart:async';
import 'dart:io';
import 'dart:isolate';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

import 'support/old_memory_schema.dart';

void _openArchive((String, SendPort) input) {
  final (path, port) = input;
  final db = sqlite3.open(path);
  var entered = false;
  db.trace = SqliteTraceCallback(
    (event) {
      if (!entered && event is SqliteTraceStatement && event.sql == 'BEGIN IMMEDIATE') {
        entered = true;
        port.send('waiting');
      }
      return 0;
    },
    row: false,
    profile: false,
  );
  try {
    final store = CompanionMemoryStore(db, nowMilliseconds: () => 10000);
    final id = store.archiveId;
    store.close();
    port.send(id);
  } on DshRemoteException catch (error) {
    port.send(error.code);
  } on Object catch (error) {
    port.send(error.toString());
  }
}

Future<List<String>> _overlap(String file, {bool newerWriter = false}) async {
  final gate = sqlite3.open(file);
  final port = ReceivePort();
  final started = Completer<void>();
  final finished = Completer<List<String>>();
  final results = <String>[];
  var waiting = 0;
  port.listen((event) {
    if (event == 'waiting') {
      if (++waiting == 2) started.complete();
    } else {
      results.add(event as String);
      if (results.length == 2) finished.complete(results);
    }
  });
  try {
    gate.execute('BEGIN IMMEDIATE');
    await Future.wait([for (var i = 0; i < 2; i++) Isolate.spawn(_openArchive, (file, port.sendPort))]);
    // SQLite reports that both constructors have reached their first write transaction.
    await started.future.timeout(const Duration(seconds: 5));
    if (newerWriter) {
      gate.execute(
        'CREATE TABLE future_marker(value INTEGER); INSERT INTO future_marker VALUES(41); PRAGMA user_version=25',
      );
    }
    gate.execute('COMMIT');
    return await finished.future.timeout(const Duration(seconds: 10));
  } finally {
    port.close();
    gate.close();
  }
}

void main() {
  for (final version in [0, 4, 16, 19, 23, 24]) {
    test('overlapping opens of a v$version archive preserve one identity and its original messages', () async {
      final dir = Directory.systemTemp.createTempSync('companion-two-opens-');
      addTearDown(() => dir.deleteSync(recursive: true));
      final path = '${dir.path}/memory.sqlite';
      String? id;
      if (version != 0) {
        final db = sqlite3.open(path);
        final previous = CompanionMemoryStore(db, nowMilliseconds: () => 10000);
        id = previous.archiveId;
        previous.submitMessage(
          id: 'before',
          sessionId: previous.lightSessionId,
          text: '带上雨伞。',
          saidAtUtc: 9000,
          offsetMinutes: 480,
        );
        if (version < 24) restoreOldMemorySchema(db, version);
        previous.close();
      }
      final opened = await _overlap(path);
      final db = sqlite3.open(path);
      addTearDown(db.close);
      expect(db.userVersion, 24);
      final archive = db.select('SELECT id FROM memory_archive').single['id'];
      expect(opened, [archive, archive]);
      if (id != null) {
        expect(archive, id);
        expect(db.select("SELECT text FROM memory_messages WHERE id='before'").single['text'], '带上雨伞。');
      }
      expect(db.select('PRAGMA foreign_key_check'), isEmpty);
    });
  }

  for (final version in [4, 24]) {
    test('a newer writer ahead of two v$version openers keeps its version and data', () async {
      final dir = Directory.systemTemp.createTempSync('companion-newer-writer-');
      addTearDown(() => dir.deleteSync(recursive: true));
      final path = '${dir.path}/memory.sqlite';
      final db = sqlite3.open(path);
      final previous = CompanionMemoryStore(db, nowMilliseconds: () => 10000);
      if (version < 24) restoreOldMemorySchema(db, version);
      previous.close();
      expect(await _overlap(path, newerWriter: true), ['companion/newer-store', 'companion/newer-store']);
      final after = sqlite3.open(path);
      addTearDown(after.close);
      expect(after.userVersion, 25);
      expect(after.select('SELECT value FROM future_marker').single['value'], 41);
      if (version == 4) {
        expect(
          after.select('PRAGMA table_info(memory_migrations)').map((r) => r['name']),
          isNot(contains('source_fingerprint')),
        );
      }
    });
  }
}
