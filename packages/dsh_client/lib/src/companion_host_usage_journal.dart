part of 'companion_memory_store.dart';

/// The bridge may retire after a successful GET. Keep the returned observation
/// on this phone until the original delivery can accept it.
extension CompanionHostUsageJournal on CompanionMemoryStore {
  bool deferHostChatUsage({
    required String archiveId,
    required String deliveryId,
    required Map<String, Object?> snapshot,
  }) {
    final raw = _canonicalJson(CompanionChatUsageSnapshot.fromJson(snapshot).toJson());
    final checksum = _screenUsageChecksum([archiveId, deliveryId, raw]);
    return _withScreenUsageJournal(create: true, (journal) {
      journal.execute('''CREATE TABLE IF NOT EXISTS host_chat_snapshots (
        checksum TEXT PRIMARY KEY, archive_id TEXT NOT NULL, delivery_id TEXT NOT NULL, snapshot TEXT NOT NULL
      )''');
      journal.execute('INSERT OR IGNORE INTO host_chat_snapshots VALUES(?,?,?,?)', [
        checksum,
        archiveId,
        deliveryId,
        raw,
      ]);
    });
  }

  bool retryDeferredHostChatUsage() {
    var changed = false;
    _withScreenUsageJournal(create: false, (journal) {
      if (journal.select("SELECT 1 FROM sqlite_schema WHERE name='host_chat_snapshots' AND type='table'").isEmpty) {
        return;
      }
      final archiveId = archive['id'];
      for (final saved in journal.select('SELECT * FROM host_chat_snapshots WHERE archive_id=? ORDER BY rowid', [
        archiveId,
      ])) {
        final id = saved['delivery_id'] as String, raw = saved['snapshot'] as String;
        if (_screenUsageChecksum([archiveId, id, raw]) == saved['checksum']) {
          // Import enforces the original binding and monotonically increasing receipt revisions.
          try {
            if (importHostChatUsage(deliveryId: id, snapshot: jsonDecode(raw) as Map<String, Object?>)) changed = true;
          } on DshRemoteException catch (error) {
            if (error.code != _conflict.code) rethrow;
          }
        }
        // BUSY above leaves this exact observation intact. A crash after main commit is safe to replay.
        journal.execute('DELETE FROM host_chat_snapshots WHERE checksum=?', [saved['checksum']]);
      }
    });
    return changed;
  }
}
