import 'dart:io';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

void main() {
  for (final longerFirst in [false, true]) {
    test('a cold final presence checkpoint keeps the longest matching measurement (longer first: $longerFirst)', () {
      final directory = Directory.systemTemp.createTempSync('companion-final-presence-');
      addTearDown(() => directory.deleteSync(recursive: true));
      final path = '${directory.path}/memory.sqlite';
      final start = DateTime.utc(2026, 11, 20, 23, 59).millisecondsSinceEpoch;
      final database = sqlite3.open(path);
      final owner = CompanionMemoryStore(database, nowMilliseconds: () => start);
      final role = owner.ensureCompanionCharacter(sourceKey: 'local:clock')['id'] as String;
      final writer = sqlite3.open(path);
      writer.execute('BEGIN IMMEDIATE');
      try {
        void submit(int time, {int shift = 0, int offset = 0}) {
          expect(
            () => owner.recordCompanionPresence(
              characterId: role,
              segmentId: 'session-one',
              startedAtMs: start + shift,
              elapsedMs: time,
              offsetMinutes: offset,
              finalCheckpoint: true,
            ),
            throwsA(isA<SqliteException>().having((error) => error.resultCode, 'resultCode', SqlError.SQLITE_BUSY)),
          );
        }
        submit(longerFirst ? 90000 : 60000);
        submit(500000, shift: 1);
        submit(500000, offset: 60);
        submit(longerFirst ? 60000 : 90000);
        submit(60000);
        expect(database.select('SELECT * FROM memory_affinity_presence'), isEmpty);
        owner.close();
      } finally {
        writer.execute('ROLLBACK');
        writer.close();
      }

      for (var pass = 0; pass < 2; pass++) {
        final cold = sqlite3.open(path);
        final recovered = CompanionMemoryStore(cold, nowMilliseconds: () => start + 2 * Duration.millisecondsPerDay);
        try {
          recovered.settleCompanionAffinity(nowMs: start + 2 * Duration.millisecondsPerDay, offsetMinutes: 0);
          final segment = cold.select('SELECT * FROM memory_affinity_presence').single;
          expect([segment['started_at_ms'], segment['offset_minutes'], segment['elapsed_ms']], [start, 0, 90000]);
          expect(
            {
              for (final row in cold.select('SELECT * FROM memory_affinity_days WHERE companionship_ms>0'))
                row['local_day']: row['companionship_ms'],
            },
            {'2026-11-20': 60000, '2026-11-21': 30000},
          );
        } finally {
          recovered.close();
        }
      }
    });
  }
}
