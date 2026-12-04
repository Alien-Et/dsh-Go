import 'dart:io';

import 'package:dsh_app/companion/companion_screen_origins.dart';
import 'package:dsh_client/companion.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';
import 'package:sqlite3/sqlite3.dart';

class _Preferences extends InMemorySharedPreferencesStore {
  _Preferences(this.refuse, Map<String, Object> saved) : super.withData(saved);
  final bool refuse;

  @override
  Future<bool> setValue(String valueType, String key, Object value) =>
      refuse ? Future.value(false) : super.setValue(valueType, key, value);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const session = 'room:🌊';
  const a = 'ssh:original';
  const b = 'ssh:restored';
  const first = 'screen:$session:00000000-0000-4000-8000-000000000001';
  const second = 'screen:$session:00000000-0000-4000-8000-000000000002';
  const legacy = 'screen:$session:00000000-0000-8000-8000-000000000003';
  const unbound = 'screen::00000000-0000-4000-8000-000000000004';

  for (final scenario in [(refuse: false, shared: true), (refuse: true, shared: true), (refuse: true, shared: false)]) {
    final (:refuse, :shared) = scenario;
    test('cold source routing after a preference write (refused: $refuse, shared: $shared)', () async {
      final originalPreferences = SharedPreferencesStorePlatform.instance;
      final directory = Directory.systemTemp.createTempSync('screen-owners');
      final path = '${directory.path}/memory.sqlite';
      final preferences = _Preferences(refuse, {});
      void install(SharedPreferencesStorePlatform backend) {
        SharedPreferences.resetStatic();
        SharedPreferencesStorePlatform.instance = backend;
      }
      CompanionMemoryStore open() => CompanionMemoryStore(sqlite3.open(path), nowMilliseconds: () => 1000);
      var store = open();
      addTearDown(() {
        store.close();
        install(originalPreferences);
        directory.deleteSync(recursive: true);
      });
      install(preferences);
      final archive = store.archive['id'] as String;
      final role = store.ensureCompanionCharacter(sourceKey: 'local:fixture')['id'] as String;
      void add(String id) {
        store.submitMessage(id: id, sessionId: store.lightSessionId, role: 'assistant',
            text: '一条测试台词。', saidAtUtc: 1000, offsetMinutes: 0, characterId: role);
      }
      var origins = CompanionScreenOrigins();
      await origins.ready;
      for (final pair in [(first, a), if (shared) (second, b)]) {
        add(pair.$1);
        origins.record(archive: archive, role: role, session: session, host: pair.$2, source: pair.$1);
      }
      add(legacy);
      add(unbound);
      List<String> selected(String host, Set<String> possible) => [
        for (final row in origins.select(archive: archive, role: role, session: session, host: host,
            possibleHosts: possible, rows: store.messages())) row['id'] as String,
      ];
      if (shared) {
        expect(selected(a, {a, b}), [first, unbound]);
        expect(selected(b, {a, b}), [second, unbound]);
      } else {
        expect(selected(a, {a}), [first, legacy, unbound]);
      }
      await origins.settled;

      // Recreate both owners from durable state. The failed plugin's Dart
      // cache can contain uncommitted data and must not serve the cold read.
      final durable = await preferences.getAll();
      install(_Preferences(false, durable));
      store.close();
      store = open();
      origins = CompanionScreenOrigins();
      await origins.ready;
      expect(store.messages(), hasLength(shared ? 4 : 3));
      if (!shared) {
        expect(selected(a, {a}), [first, legacy, unbound],
            reason: 'a write failure does not discard speech from the single original room');
      } else if (refuse) {
        expect(selected(b, {a, b}), [unbound], reason: 'no durable proof for an ambiguous room');
      } else {
        expect(selected(a, {a, b}), [first, unbound]);
        expect(selected(b, {b}), [second, unbound], reason: 'retiring A does not reassign its old source');
        store.deleteMessage(id: first, expectedSourceRev: 1);
        origins.prune(store);
        await origins.settled;
        final prefs = await SharedPreferences.getInstance();
        expect(prefs.getKeys().map(prefs.get).join(), isNot(contains(first)));
        expect(selected(b, {a, b}), [second, unbound]);
      }
      await origins.settled;
    });
  }
}
