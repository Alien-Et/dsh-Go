part of 'companion_memory_store.dart';

/// The bridge may retire after a successful GET. Keep the returned observation
/// on this phone until the original delivery can accept it.
extension CompanionHostUsageJournal on CompanionMemoryStore {
  bool deferHostChatUsage({
    required String archiveId,
    required String deliveryId,
    required Map<String, Object?> snapshot,
    int? observedAtMs,
  }) {
    final observed = _checkedNow(observedAtMs);
    final raw = _canonicalJson(CompanionChatUsageSnapshot.fromJson(snapshot).toJson());
    final checksum = _screenUsageChecksum([archiveId, deliveryId, raw, observed]);
    return _withScreenUsageJournal(create: true, (journal) {
      journal.execute('''CREATE TABLE IF NOT EXISTS observed_host_usage (
        checksum TEXT PRIMARY KEY, archive_id TEXT NOT NULL, delivery_id TEXT NOT NULL,
        snapshot TEXT NOT NULL, observed_at_ms INTEGER NOT NULL
      )''');
      journal.execute('INSERT OR IGNORE INTO observed_host_usage VALUES(?,?,?,?,?)', [
        checksum,
        archiveId,
        deliveryId,
        raw,
        observed,
      ]);
    });
  }

  bool retryDeferredHostChatUsage() {
    var changed = false;
    _withScreenUsageJournal(create: false, (journal) {
      final tables = journal
          .select(
            "SELECT name FROM sqlite_schema WHERE type='table' AND name IN ('host_chat_snapshots','observed_host_usage')",
          )
          .map((row) => row['name'])
          .toSet();
      final archiveId = archive['id'];
      // The first format had no phone observation clock. Old code can read its own entries in either direction.
      for (final table in ['host_chat_snapshots', 'observed_host_usage']) {
        if (!tables.contains(table)) continue;
        for (final saved in journal.select('SELECT * FROM $table WHERE archive_id=? ORDER BY rowid', [archiveId])) {
          final id = saved['delivery_id'] as String, raw = saved['snapshot'] as String;
          final observed = table == 'observed_host_usage' ? saved['observed_at_ms'] as int : null;
          if (_screenUsageChecksum([archiveId, id, raw, ?observed]) == saved['checksum']) {
            // Import validates the original binding and the revision of every physical receipt.
            try {
              if (importHostChatUsage(
                deliveryId: id,
                snapshot: jsonDecode(raw) as Map<String, Object?>,
                observedAtMs: observed,
              )) {
                changed = true;
              }
            } on DshRemoteException catch (error) {
              if (error.code != _conflict.code) rethrow;
            }
          }
          // BUSY above leaves the exact observation intact. A crash after main commit replays it once more.
          journal.execute('DELETE FROM $table WHERE checksum=?', [saved['checksum']]);
        }
      }
    });
    return changed;
  }
}
