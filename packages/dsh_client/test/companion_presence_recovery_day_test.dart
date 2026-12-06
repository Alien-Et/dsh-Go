import 'dart:io';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

void main() {
  for (final differentOffsets in [false, true]) {
    for (final olderKeyFirst in [false, true]) {
      test('a cold presence replay preserves the first policy day (offsets differ: $differentOffsets, '
          'older key first: $olderKeyFirst)', () {
        final directory = Directory.systemTemp.createTempSync('presence-recovery-day-');
        addTearDown(() => directory.deleteSync(recursive: true));
        final now = DateTime.utc(2026, 12, 4).millisecondsSinceEpoch;
        final early = (
          segment: olderKeyFirst ? 'a' : 'z',
          start: (differentOffsets ? DateTime.utc(2026, 12, 2, 11, 59, 20) : DateTime.utc(2026, 12, 1, 23, 59, 20))
              .millisecondsSinceEpoch,
          offset: differentOffsets ? -720 : 0,
          elapsed: 60000,
        );
        final late = (
          segment: olderKeyFirst ? 'z' : 'a',
          start: (differentOffsets ? DateTime.utc(2026, 12, 1, 18, 30) : DateTime.utc(2026, 12, 2, 8, 30))
              .millisecondsSinceEpoch,
          offset: differentOffsets ? 840 : 0,
          elapsed: 90000,
        );

        Map<String, Object?> observe({required bool locked}) {
          final path = '${directory.path}/${locked ? 'locked' : 'direct'}.sqlite';
          final owner = CompanionMemoryStore(sqlite3.open(path), nowMilliseconds: () => now);
          final role = owner.ensureCompanionCharacter(sourceKey: 'local:day-order')['id'] as String;
          expect(owner.companionAffinity(characterId: role), isNull);
          final blocker = sqlite3.open(path);
          if (locked) blocker.execute('BEGIN IMMEDIATE');
          for (final segment in locked ? [late, early] : [early, late]) {
            void checkpoint() => owner.recordCompanionPresence(
              characterId: role,
              segmentId: segment.segment,
              startedAtMs: segment.start,
              elapsedMs: segment.elapsed,
              offsetMinutes: segment.offset,
              finalCheckpoint: true,
            );
            if (locked) {
              expect(
                checkpoint,
                throwsA(isA<SqliteException>().having((e) => e.resultCode, 'busy', SqlError.SQLITE_BUSY)),
              );
            } else {
              checkpoint();
            }
          }
          owner.close();
          if (locked) blocker.execute('ROLLBACK');
          blocker.close();

          Map<String, Object?> cold() {
            final db = sqlite3.open(path);
            final reader = CompanionMemoryStore(db, nowMilliseconds: () => now);
            try {
              reader.settleCompanionAffinity(nowMs: now, offsetMinutes: 480);
              final affinity = reader.companionAffinity(characterId: role)!;
              return {
                for (final name in [
                  'policy_started_day',
                  'first_active_day',
                  'first_met_ms',
                  'settled_through_day',
                  'score_milli',
                  'peak_milli',
                ])
                  name: affinity[name],
                'days': [
                  for (final row in db.select(
                    'SELECT local_day,companionship_ms,offset_minutes FROM memory_affinity_days '
                    'WHERE character_id=? ORDER BY local_day',
                    [role],
                  ))
                    row.values.toList(),
                ],
              };
            } finally {
              reader.close();
            }
          }

          final result = cold();
          expect(cold(), result);
          return result;
        }

        final direct = observe(locked: false);
        expect(direct['policy_started_day'], '2026-12-01');
        expect(direct['days'], [
          ['2026-12-01', 40000, early.offset],
          ['2026-12-02', 110000, early.offset],
        ]);
        expect(observe(locked: true), direct);
      });
    }
  }
}
