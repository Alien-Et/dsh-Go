import 'dart:convert';
import 'dart:io';

import 'package:dsh_client/companion.dart';
import 'package:sqlite3/sqlite3.dart';
import 'package:test/test.dart';

void main() {
  for (final conflict in [false, true]) {
    test('an unsent proof must match the first deferred usage (conflict $conflict)', () {
      final directory = Directory.systemTemp.createTempSync('companion-deferred-conflict-');
      addTearDown(() => directory.deleteSync(recursive: true));
      final path = '${directory.path}/memory.sqlite';
      var store = CompanionMemoryStore(sqlite3.open(path), nowMilliseconds: () => 1800000000000);
      final archive = store.archive['id']! as String;
      final request = store.reserveRequest(
        category: 'chat',
        provider: 'p',
        model: 'm',
        inputTokens: 7,
        outputTokens: 3,
      )!;
      store.markRequestUncertain(request);
      const first = {'usage_semantics': 'unknown', 'terminal': 'provider_error', 'phase': 'preflight'};
      const other = {'usage_semantics': 'unknown', 'terminal': 'provider_error', 'phase': 'different'};
      bool save(Map<String, Object?> usage, {bool notSent = false}) => store.deferScreenUsage(
        archiveId: archive,
        requestId: request,
        provider: 'p',
        model: 'm',
        usage: usage,
        notSent: notSent,
      );
      final held = sqlite3.open(path)..execute('BEGIN IMMEDIATE');
      try {
        expect(save(first), isTrue);
        expect(save(first), isTrue);
        expect(save(conflict ? other : first, notSent: true), !conflict);
        final journal = sqlite3.open('$path.screen-usage.sqlite');
        try {
          expect(journal.select('SELECT raw_usage FROM receipts').single['raw_usage'], jsonEncode(first));
          if (journal.select("SELECT 1 FROM sqlite_master WHERE name='unsent_receipts'").isNotEmpty) {
            expect(journal.select('SELECT * FROM unsent_receipts'), hasLength(conflict ? 0 : 1));
          }
        } finally {
          journal.close();
        }
        expect(save(first, notSent: true), isTrue);
      } finally {
        held.execute('ROLLBACK');
        held.close();
        store.close();
      }
      store = CompanionMemoryStore(sqlite3.open(path), nowMilliseconds: () => 1800000000000);
      addTearDown(() => store.close());
      store.retryDeferredScreenUsage();
      final row = store.requests().single;
      expect(
        [row['id'], row['state'], row['terminal'], row['raw_usage'], row['sent_at_ms']],
        [request, 'released', 'not_sent', first, null],
      );
    });
  }
}
