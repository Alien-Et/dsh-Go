import 'dart:async';

import 'package:dsh_app/companion/companion_agent.dart';
import 'package:dsh_app/companion/companion_screen_observer.dart';
import 'package:dsh_app/companion/companion_screen_pace.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;

// These exercise the real local policy with explicit display/user events.
// They do not assert a real overlay acknowledgement, model call, or device capture.
CompanionScreenReading reading({
  double salience = .9,
  bool busy = false,
  String scene = 'other',
  String quip = '这一步很稳',
}) =>
    CompanionScreenReading(scene: scene, mood: 'calm', salience: salience, busy: busy, quip: quip, emotion: 'neutral');

void main() {
  test('glances follow the chosen frequency; only quiet backs off, and a newer user reply resets it', () {
    final beforeAnyScreenLine = CompanionScreenPace()
      ..cheapStarted(0)
      ..userSpoke(1000);
    expect(beforeAnyScreenLine.cheapDue(15999), isFalse);
    expect(
      beforeAnyScreenLine.cheapDue(16000),
      isTrue,
      reason: 'any recent real user reply applies, without a prior screen line',
    );
    beforeAnyScreenLine.cheapStarted(120000);
    expect(beforeAnyScreenLine.cheapDue(136000), isFalse, reason: 'the recent-user factor expires after two minutes');
    expect(beforeAnyScreenLine.cheapDue(140000), isTrue);
    final pace = CompanionScreenPace()..frequency = 'quiet';
    expect(pace.cheapDue(1000), isTrue);
    pace.cheapStarted(1000);
    expect(pace.unanswered, 0);
    expect(pace.cheapDue(60999), isFalse);
    expect(pace.cheapDue(61000), isTrue);
    pace.shown(1000, reading(), quip: true);
    pace.shown(2000, reading(), quip: true);
    expect(pace.unanswered, 2);
    expect(pace.cheapDue(75999), isFalse);
    expect(pace.cheapDue(76000), isTrue);
    for (final at in [3000, 4000, 5000, 6000]) {
      pace.shown(at, reading(), quip: true);
    }
    expect(pace.cheapDue(120999), isFalse);
    expect(pace.cheapDue(121000), isTrue, reason: 'unanswered lines slow her to twice at most');
    pace.frequency = 'live';
    expect(pace.cheapDue(5999), isFalse);
    expect(pace.cheapDue(6000), isTrue, reason: 'only quiet backs off');
    pace.frequency = 'quiet';
    pace.userSpoke(7000);
    expect(pace.unanswered, 0);
    pace.cheapStarted(7000);
    expect(pace.cheapDue(54999), isFalse);
    expect(pace.cheapDue(55000), isTrue, reason: 'recent genuine reply applies the 0.8 factor');
    pace.shown(8000, reading(), quip: true);
    pace.userSpoke(7000);
    expect(pace.unanswered, 1, reason: 'the same old user timestamp is not a new reply');
  });

  test('asides need an empty high-salience quip or a recent reply, with the existing timing and busy limits', () {
    final pace = CompanionScreenPace();
    expect(pace.seriousDue(100000, reading(), userBusy: false), isFalse,
      reason: 'a ready quip needs no second model request');
    expect(pace.seriousDue(100000, reading(quip: '', salience: .84), userBusy: false), isFalse);
    expect(pace.seriousDue(100000, reading(quip: '', salience: .85), userBusy: true), isTrue);
    expect(pace.waitsForIdle(reading(salience: .8)), isTrue);
    pace.userSpoke(100000);
    expect(pace.seriousDue(99999, reading(quip: '', salience: 1), userBusy: false), isFalse);
    expect(pace.seriousDue(102999, reading(salience: 1), userBusy: false), isFalse);
    expect(pace.seriousDue(103000, reading(salience: .69), userBusy: false), isFalse);
    expect(pace.seriousDue(103000, reading(salience: .7), userBusy: false), isTrue);
    expect(pace.seriousDue(103000, reading(salience: .84), userBusy: true), isFalse);
    expect(pace.seriousDue(103000, reading(salience: .85), userBusy: true), isTrue);
    expect(pace.seriousDue(103000, reading(salience: .8, busy: true), userBusy: false), isFalse);
    pace.seriousStarted(103000);
    expect(pace.seriousDue(150999, reading(), userBusy: false), isFalse);
    expect(pace.seriousDue(151000, reading(), userBusy: false), isTrue, reason: 'a recent reply applies 0.8');
    expect(pace.seriousDue(220000, reading(), userBusy: false), isTrue);
    expect(pace.seriousDue(220001, reading(), userBusy: false), isFalse,
      reason: 'the existing two-minute recent-user window has expired');
    expect(pace.seriousDue(220001, reading(quip: ''), userBusy: false), isTrue);

    for (final (frequency, gap) in [('normal', 60000), ('quiet', 180000)]) {
      final spaced = CompanionScreenPace()..frequency = frequency;
      expect(spaced.seriousDue(0, reading(salience: 1), userBusy: false), isFalse, reason: frequency);
      expect(spaced.seriousDue(0, reading(quip: '', salience: .84), userBusy: false), isFalse, reason: frequency);
      expect(spaced.seriousDue(0, reading(quip: '', salience: .85), userBusy: false), isTrue, reason: frequency);
      spaced.seriousStarted(0);
      expect(spaced.seriousDue(gap - 1, reading(quip: ''), userBusy: false), isFalse, reason: frequency);
      expect(spaced.seriousDue(gap, reading(quip: ''), userBusy: false), isTrue, reason: frequency);
    }
  });

  test('chatty and live never ask for an aside, even after a reply or an empty high-salience quip', () {
    for (final frequency in ['chatty', 'live']) {
      for (final int? replyAt in [null, 100000]) {
        final pace = CompanionScreenPace()
          ..frequency = frequency
          ..userSpoke(replyAt);
        expect(pace.seriousDue(103000, reading(quip: '', salience: 1), userBusy: false), isFalse,
          reason: '$frequency, reply: $replyAt');
        expect(pace.seriousDue(103000, reading(salience: 1), userBusy: false), isFalse,
          reason: '$frequency, reply: $replyAt');
        expect(pace.waitsForIdle(reading(salience: .5)), isFalse);
      }
    }
  });

  test('short structured readings and recent similar quips are bounded', () {
    final value = <String, Object?>{
      'scene': 'coding',
      'mood': 'calm',
      'salience': .9,
      'busy': false,
      'quip': '这一步很稳',
      'emotion': 'neutral',
    };
    final decoded = CompanionScreenReading.parse(value)!;
    expect(decoded.scene, 'coding');
    expect(CompanionScreenReading.parse({...value, 'salience': double.nan})?.salience, 0);
    expect(CompanionScreenReading.parse({...value, 'busy': 'false'})?.busy, isFalse);
    final long = CompanionScreenReading.parse({...value, 'quip': List.filled(31, '字').join()})!;
    expect(long.quip, isEmpty, reason: 'only the quip too long for her bubble is dropped');
    expect(long.scene, 'coding');
    expect(CompanionScreenReading.parse({...value, 'quip': List.filled(30, '字').join()})!.quip.runes, hasLength(30));
    final pace = CompanionScreenPace();
    expect(pace.quipIsNew(decoded.quip), isTrue);
    pace.shown(1000, decoded, quip: true);
    expect(pace.quipIsNew('这一步，很稳！'), isFalse);
    expect(pace.quipIsNew('这一步很稳呀'), isFalse);
    expect(pace.quipIsNew('等这一局结束再聊'), isTrue);
  });

  test('short quips strip marks before repeat checks without extending the raw limit', () {
    final value = <String, Object?>{
      'scene': 'coding',
      'mood': 'calm',
      'salience': .9,
      'busy': false,
      'quip': '[表情:开心]这一步很稳',
      'emotion': 'neutral',
    };
    final decoded = CompanionScreenReading.parse(value)!;
    expect(decoded.quip, '这一步很稳');
    expect(decoded.emotion, 'calm');
    final pace = CompanionScreenPace()..shown(1000, reading(), quip: true);
    expect(pace.quipIsNew(decoded.quip), isFalse);

    final marksOnly = CompanionScreenReading.parse({...value, 'quip': '[动作:点头]'})!;
    expect(marksOnly.quip, isEmpty);
    expect(marksOnly.scene, 'coding');
    expect(pace.quipIsNew(marksOnly.quip), isFalse);

    final rawLong = '[表情:开心]${List.filled(24, '字').join()}';
    expect(rawLong.runes, hasLength(31));
    expect(CompanionScreenReading.parse({...value, 'quip': rawLong})!.quip, isEmpty);
  });

  test('one malformed screen field does not discard her usable words', () {
    const value = <String, Object?>{
      'scene': 'coding', 'mood': 'calm', 'salience': .9, 'busy': false,
      'quip': '这次的报错终于定位到了。', 'emotion': 'happy',
    };
    for (final (key, input, expected) in <(String, Object?, Object)>[
      ('scene', 42, 'other'), ('scene', ' Coding ', 'coding'), ('scene', 'unknown', 'other'),
      ('mood', false, 'calm'), ('mood', List.filled(41, '🌙').join(), List.filled(40, '🌙').join()),
      ('salience', '0.8', .8), ('salience', 'bad', 0.0), ('salience', null, 0.0),
      ('salience', double.nan, 0.0), ('salience', double.infinity, 0.0),
      ('salience', -0.5, 0.0), ('salience', 1.5, 1.0),
      ('busy', ' true ', true), ('busy', 'FALSE', false), ('busy', null, false),
      ('quip', <String>['not a string'], ''), ('emotion', 42, 'calm'),
    ]) {
      final parsed = CompanionScreenReading.parse({...value, key: input});
      expect(parsed, isNotNull, reason: '$key: $input');
      final fields = <String, Object>{
        'scene': parsed!.scene, 'mood': parsed.mood, 'salience': parsed.salience,
        'busy': parsed.busy, 'quip': parsed.quip, 'emotion': parsed.emotion,
      };
      expect(fields[key], expected, reason: '$key: $input');
      if (key != 'quip') expect(parsed.quip, value['quip']);
    }
    expect(CompanionScreenReading.parse(null), isNull);
    expect(CompanionScreenReading.parse(const {}), isNull);
    expect(CompanionScreenReading.parse(const {'error': 'could not read the image'}), isNull,
      reason: 'an object with no reading field is not a quiet reading');
    final sceneOnly = CompanionScreenReading.parse(const {'scene': 'video'});
    expect(sceneOnly, isNotNull, reason: 'missing optional model fields become a quiet reading');
    expect((sceneOnly!.scene, sceneOnly.mood, sceneOnly.salience, sceneOnly.busy, sceneOnly.quip, sceneOnly.emotion),
      ('video', 'calm', 0.0, false, '', 'calm'));
  });

  test('screen emotions use the same Chinese names and legal faces as her replies', () {
    const names = {
      'happy': 'happy', 'shy': 'shy', 'sad': 'sad', 'angry': 'angry', 'surprised': 'surprised',
      'confused': 'confused', 'smug': 'smug', 'sleepy': 'sleepy', 'worried': 'worried', 'calm': 'calm',
      '开心': 'happy', '高兴': 'happy', '害羞': 'shy', '脸红': 'shy', '难过': 'sad', '伤心': 'sad',
      '生气': 'angry', '黑脸': 'angry', '惊讶': 'surprised', '疑惑': 'confused', '困惑': 'confused',
      '得意': 'smug', '困': 'sleepy', '犯困': 'sleepy', '担心': 'worried', '平静': 'calm',
      ' HAPPY ': 'happy', 'neutral': 'calm', 'unrecognized': 'calm', '': 'calm',
    };
    for (final entry in names.entries) {
      final parsed = CompanionScreenReading.parse({
        'scene': 'reading', 'mood': 'calm', 'salience': .9, 'busy': false,
        'quip': '这一段有个有趣的转折。', 'emotion': entry.key,
      });
      expect(parsed?.emotion, entry.value, reason: entry.key);
      expect(parsed?.quip, '这一段有个有趣的转折。');
    }
  });

  test('a line she said lately, kept on the phone, is not said again', () {
    final earlier = [(text: 'Star 又涨了，好厉害！', at: 0), (text: '这一轮测试还剩 18 个失败。', at: 0)];
    expect(companionScreenLineRepeats('star又涨了 好厉害', earlier), isTrue);
    expect(companionScreenLineRepeats('这一轮测试，还剩18个失败！', earlier), isTrue);
    // Progress is news, however alike the words; the newest such line decides.
    expect(companionScreenLineRepeats('这一轮测试还剩 1 个失败。', earlier), isFalse);
    final back = [...earlier, (text: '这一轮测试还剩 1 个失败。', at: 0)];
    expect(companionScreenLineRepeats('这一轮测试还剩 18 个失败。', back), isFalse);
    expect(companionScreenLineRepeats('这一轮测试，还剩1个失败！', back), isTrue);
    expect(companionScreenLineRepeats('CPU 占用 18%', [(text: 'CPU 占用 1.8%', at: 0)]), isFalse);
    expect(companionScreenLineRepeats('CPU占用1.8%！', [(text: 'CPU 占用 1.8%', at: 0)]), isTrue);
    expect(companionScreenLineRepeats('室外 18°C', [(text: '室外 -18°C', at: 0)]), isFalse);
    expect(companionScreenLineRepeats('室外-18°C！', [(text: '室外 -18°C', at: 0)]), isTrue);
    // The same thing in other words is left to her model, which is shown these.
    expect(companionScreenLineRepeats('Star 又涨了呀', earlier), isFalse);
    expect(companionScreenLineRepeats('这关的 Boss 好难打', earlier), isFalse);
    expect(companionScreenLineRepeats('！！', earlier), isFalse);
    expect(companionScreenLineRepeats('Star 又涨了，好厉害！', const []), isFalse);
  });

  test('recent quips last thirty minutes instead of twelve presentations', () {
    const line = '紫藤绕过石桥了。';
    final pace = CompanionScreenPace()..shown(0, reading(quip: line), quip: true);
    for (var i = 1; i <= 13; i++) {
      pace.shown(i * 1000, reading(quip: '画面中第$i处新变化。'), quip: true);
    }
    expect(pace.quipIsNew(line), isFalse, reason: 'thirteen newer lines cannot erase a recent observation');
    pace.shown(30 * 60000, reading(quip: ''), quip: false);
    expect(pace.quipIsNew(line), isFalse, reason: 'the thirty-minute boundary is inclusive');
    pace.shown(30 * 60000 + 1, reading(quip: ''), quip: false);
    expect(pace.quipIsNew(line), isTrue, reason: 'elapsed time, not a presentation count, ends the window');
  });

  test('generic prefixes do not turn scores or ratios into clock times', () {
    for (final (earlier, line) in [
      ('现在1:10，落后不少。', '现在2:10，落后不少。'),
      ('已经1:10，比分还没追上。', '已经2:10，比分还没追上。'),
      ('都1:10了，分差拉大了。', '都2:10了，分差拉大了。'),
      ('现在1:10，比例差距太大。', '现在2:10，比例差距太大。'),
    ]) {
      expect(companionScreenLineRepeats(line, [(text: earlier, at: 0)]), isFalse, reason: '$earlier → $line');
      final pace = CompanionScreenPace()..shown(0, reading(quip: earlier), quip: true);
      expect(pace.quipIsNew(line, now: 1000), isTrue, reason: '$earlier → $line');
    }
  });

  test('clock changes are the same observation while other numbers remain news', () {
    for (final (earlier, line) in [
      ('都1点了还不睡。', '都1点05了还不睡。'),
      ('都1点钟了还不睡。', '都1点05了还不睡。'),
      ('凌晨1点了还不睡。', '凌晨01:05了还不睡。'),
      ('都一点了还不睡。', '都一点零五分了还不睡。'),
      ('都二十三点了还不睡。', '都零点零五分了还不睡。'),
      ('时间已经23:59了，该休息了。', '时间已经00:01了，该休息了。'),
      ('现在9点半，窗外真亮。', '现在10点一刻，窗外真亮。'),
      ('时钟显示12：01：04，服务器还剩18个失败。', '时钟显示12:02:05，服务器还剩18个失败。'),
      ('已经凌晨1:10了，还在刷。', '已经凌晨1:12了，还在刷。'),
      ('都到了深夜23:58了，还在刷。', '都到了深夜23:59了，还在刷。'),
      ('已经凌晨1点10分了，还在刷。', '已经凌晨1点12分了，还在刷。'),
      ('屏幕右上角的时钟显示12:01，服务器正常。', '屏幕右上角的时钟显示12:02，服务器正常。'),
    ]) {
      expect(companionScreenLineRepeats(line, [(text: earlier, at: 0)]), isTrue, reason: '$earlier → $line');
    }
    for (final (earlier, line) in [
      ('时钟显示12:01，服务器还剩18个失败。', '时钟显示12:02，服务器还剩1个失败。'),
      ('CPU占用1.8%。', 'CPU占用18%。'),
      ('还剩1分钟就结束。', '还剩5分钟就结束。'),
      ('第1点建议很实用。', '第2点建议很实用。'),
      ('比分1:10，落后不少。', '比分2:10，落后不少。'),
      ('剩余时间是1:10，快点。', '剩余时间是0:50，快点。'),
      ('税率1点5%，还不算高。', '税率2点5%，还不算高。'),
      ('还剩1点5分钟就结束。', '还剩2点5分钟就结束。'),
      ('这12点建议很实用。', '这13点建议很实用。'),
      ('已经1点5小时了。', '已经2点5小时了。'),
      ('已经1点5分钟了。', '已经2点5分钟了。'),
      ('已经1点五分钟了。', '已经2点五分钟了。'),
      ('已经01:10:05分钟了。', '已经02:10:05分钟了。'),
      ('已经1点5 分钟了。', '已经2点5 分钟了。'),
      ('已经1点5 小时了。', '已经2点5 小时了。'),
      ('已经1点5 %了。', '已经2点5 %了。'),
      ('已经1点5分 钟了。', '已经2点5分 钟了。'),
      ('已经1点5 小 时了。', '已经2点5 小 时了。'),
      ('已经01:10:05　分钟了。', '已经02:10:05　分钟了。'),
      ('现在还剩1 5项。', '现在还剩15项。'),
      ('已经1点5元了。', '已经2点5元了。'),
      ('现在1点5公斤了。', '现在2点5公斤了。'),
      ('都1点伤害了。', '都2点伤害了。'),
      ('都二十九点了。', '都三十九点了。'),
      ('价格已经1点05了。', '价格已经2点05了。'),
    ]) {
      expect(companionScreenLineRepeats(line, [(text: earlier, at: 0)]), isFalse, reason: '$earlier → $line');
    }
  });

  test('her screen lines go to her model with how many minutes ago', () {
    const now = 10 * 60 * 60 * 1000;
    final lines = [(text: '第一句。', at: now - 25 * 60 * 1000 - 5), (text: '第二句。', at: now + 3000)];
    expect(companionScreenLinesInput(lines, now: now), [
      {'text': '第一句。', 'minutes_ago': 25},
      {'text': '第二句。', 'minutes_ago': 0},
    ]);
    expect(companionScreenLinesSaid(lines, now: now), '「第一句。」（25 分钟前）「第二句。」（0 分钟前）');
    expect(companionScreenLinesSaid(const [], now: now), isEmpty);
  });

  for (final (words, expectedOp) in [
    ('别看了', 'pause'),
    ('别看我屏幕了', 'pause'),
    ('请你先别再看我的屏幕了，好吗？！', 'pause'),
    ('麻烦你，不要看屏幕了，可以吗？', 'pause'),
    ('  你能不能先别看我屏幕了 ？ ', 'pause'),
    ('麻烦你，能不能先别看我的屏幕了？', 'pause'),
    ('请你,能不能别看我屏幕了，好吗？', 'pause'),
    ('先别吵', 'mute'),
    ('安静会儿', 'mute'),
    ('请先安静一会儿，好吗？', 'mute'),
    ('麻烦你，先别吵我了。', 'mute'),
    ('  能不能安静一会？  ', 'mute'),
    ('请你，能不能先安静会儿？', 'mute'),
    ('麻烦你,能不能安静一会儿？', 'mute'),
    ('不要停止看我的屏幕。', null),
    ('别安静，继续陪我聊。', null),
    ('不是让你别看我屏幕了。', null),
    ('我刚才说的是“别看我屏幕了”。', null),
    ('“安静会儿”', null),
    ('请解释一下“先别吵”的意思。', null),
    ('别看我屏幕了这句话听起来凶吗？', null),
    ('我们来聊聊安静会儿这句话。', null),
    ('请你不要安静会儿。', null),
    ('不要别看我屏幕了。', null),
    ('麻烦你，能不能解释一下“先别看我的屏幕了”？', null),
    ('请你,能不能不要停止看我的屏幕？', null),
  ]) {
    testWidgets('a direct screen request controls watching without treating discussion as an order: $words', (tester) async {
      const phone = MethodChannel('dsh/phone');
      const states = MethodChannel('dsh/companion_screen/state');
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final release = Completer<void>();
      final operations = <String>[];
      var enabled = true;
      var resident = false;
      var generation = 0;
      var mutedUntil = 0;
      var captures = 0;
      messenger.setMockMethodCallHandler(states, (_) async => null);
      messenger.setMockMethodCallHandler(phone, (call) async {
        final args = call.arguments as Map?;
        if (call.method == 'companionScreenState') {
          final op = args?['op'];
          if (op == 'resident') {
            resident = args?['active'] == true;
            generation++;
          } else if (op == 'pause' || op == 'mute') {
            operations.add(op as String);
            await release.future;
            if (op == 'pause') enabled = false;
            if (op == 'mute') mutedUntil = DateTime.now().millisecondsSinceEpoch + 3600000;
            generation++;
          } else if (op == 'configure' && args?['enabled'] == true) {
            enabled = true;
            mutedUntil = 0;
            generation++;
          } else if (op == 'unmute') {
            mutedUntil = 0;
            generation++;
          }
          return {'enabled': enabled, 'resident_active': resident, 'generation': generation,
            'frequency': 'live', 'vision_enabled': false, 'muted_until_ms': mutedUntil};
        }
        if (call.method == 'companionScreenSample') {
          captures++;
          return {'status': 'unknown_application'};
        }
        return null;
      });
      final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
      final observer = CompanionScreenObserver(agent: agent);
      try {
        observer.start();
        await tester.pump();
        expect(agent.onScreenUserText, isNotNull);
        agent.onScreenUserText!(words);
        // Local quiet must take effect before the native acknowledgement.
        expect(observer.state.value['enabled'], expectedOp != 'pause');
        expect(observer.state.value['muted_until_ms'], expectedOp == 'mute'
            ? greaterThan(DateTime.now().millisecondsSinceEpoch) : 0);
        await tester.pump();
        expect(operations, expectedOp == null ? isEmpty : [expectedOp]);
        await tester.pump(const Duration(seconds: 2));
        expect(captures, expectedOp == null ? 1 : 0);
        release.complete();
        await tester.pump();
        if (expectedOp != null) {
          if (expectedOp == 'pause') {
            await observer.configure(enabled: true);
          } else {
            await observer.unmute();
          }
          expect(observer.state.value['enabled'], isTrue);
          expect(observer.state.value['muted_until_ms'], 0);
          await tester.pump(const Duration(seconds: 2));
          expect(captures, 1, reason: 'the existing settings and unmute entry points restore watching');
        }
      } finally {
        if (!release.isCompleted) release.complete();
        observer.dispose();
        await tester.pump();
        agent.dispose();
        messenger.setMockMethodCallHandler(phone, null);
        messenger.setMockMethodCallHandler(states, null);
      }
    });
  }

  for (final (words, op) in [('别看了', 'pause'), ('先别吵', 'mute')]) {
    for (final restore in ['settings', 'native', 'native after failed settings']) {
      final external = restore != 'settings';
      final failedRestore = restore == 'native after failed settings';
      testWidgets('a late snapshot respects $op then resumes watching ($restore)', (tester) async {
        const phone = MethodChannel('dsh/phone');
        const states = MethodChannel('dsh/companion_screen/state');
        final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
        final outstanding = <Completer<Map<String, Object?>>>[];
        final get = Completer<Map<String, Object?>>();
        final earlierUnmute = Completer<Map<String, Object?>>();
        var generation = 1;
        var captures = 0;
        var probes = 0;
        final deadline = DateTime.now().millisecondsSinceEpoch + 3600000;
        Map<String, Object?> snapshot({bool enabled = true, int mute = 0, double cost = 0}) => {
          'enabled': enabled, 'muted_until_ms': mute, 'resident_active': true, 'generation': generation,
          'frequency': 'live', 'vision_enabled': false, 'today_estimated_cny': cost,
        };
        messenger.setMockMethodCallHandler(states, (_) async => null);
        messenger.setMockMethodCallHandler(phone, (call) async {
          final args = call.arguments as Map?;
          if (call.method == 'companionScreenSample') {
            if ((call.arguments as Map?)?['probe'] == true) {
              probes++;
              return {'status': 'unknown_application'};
            }
            captures++;
            return {'status': 'unknown_application'};
          }
          if (call.method != 'companionScreenState') return null;
          final command = args?['op'];
          if (command == null) {
            if (failedRestore && get.isCompleted) {
              return snapshot(enabled: op != 'pause', mute: op == 'mute' ? deadline : 0);
            }
            return get.future;
          }
          if (op == 'pause' && command == 'resident' && args?['active'] == true) return snapshot(mute: deadline);
          if (op == 'pause' && command == 'unmute') return earlierUnmute.future;
          if (command == 'mute' || command == 'pause') {
            final pending = Completer<Map<String, Object?>>();
            outstanding.add(pending);
            return pending.future;
          }
          if (command == 'configure' || command == 'unmute') {
            generation++;
            if (failedRestore) {
              if (command == 'unmute') throw PlatformException(code: 'error');
              return {...snapshot(enabled: false), 'error': 'invalid_or_unsaved_settings'};
            }
          }
          return snapshot();
        });
        final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
        final observer = CompanionScreenObserver(agent: agent);
        bool quiet() => op == 'pause' ? observer.state.value['enabled'] == false :
            (observer.state.value['muted_until_ms']! as int) > DateTime.now().millisecondsSinceEpoch;
        try {
          observer.start();
          await tester.pump();
          final stale = snapshot(mute: op == 'pause' ? deadline : 0, cost: 2.5);
          final refresh = observer.refresh();
          final unmute = op == 'pause' ? observer.unmute() : null;
          if (unmute != null) generation++;
          final unmuted = snapshot(cost: 2.75);
          agent.onScreenUserText!(words);
          await tester.pump();
          get.complete(stale);
          await refresh;
          expect(observer.state.value['today_estimated_cny'], 2.5);
          expect(quiet(), isTrue);
          if (unmute != null) {
            // Native ended the earlier mute before the pause, but its RPC arrives after it.
            earlierUnmute.complete(unmuted);
            await unmute;
            expect(observer.state.value['today_estimated_cny'], 2.75);
            expect(observer.state.value['muted_until_ms'], 0);
            expect(quiet(), isTrue, reason: 'an unmute does not enable watching after a later pause');
          }
          await tester.pump(const Duration(seconds: 2));
          expect(captures, 0);
          expect(probes, 0);

          // A later quiet command owns its field even if the first reply arrives.
          agent.onScreenUserText!(words);
          await tester.pump();
          expect(outstanding, hasLength(2));
          outstanding.first.complete(snapshot(enabled: op != 'pause', mute: op == 'mute' ? deadline : 0));
          await tester.pump();
          await messenger.handlePlatformMessage(states.name,
              const StandardMethodCodec().encodeSuccessEnvelope(snapshot(cost: 3.5)), (_) {});
          await tester.pump(const Duration(seconds: 2));
          expect(observer.state.value['today_estimated_cny'], 3.5);
          expect(quiet(), isTrue);
          expect(captures, 0);
          expect(probes, 0);

          generation++;
          if (external) {
            // Other settings can advance the generation without serving this command.
            await messenger.handlePlatformMessage(states.name,
                const StandardMethodCodec().encodeSuccessEnvelope(snapshot(cost: 4.5)), (_) {});
            await tester.pump();
            expect(quiet(), isTrue);
            expect(observer.state.value['today_estimated_cny'], 4.5);
          }
          generation++;
          final oldReply = snapshot(enabled: (!external || failedRestore) && op != 'pause', mute: op == 'mute' ? deadline : 0);
          if (external) {
            if (failedRestore) {
              if (op == 'pause') {
                await observer.configure(enabled: true);
              } else {
                await expectLater(observer.unmute(), throwsA(isA<PlatformException>()));
              }
              expect(quiet(), isTrue, reason: 'native still reports quiet after the failed settings change');
            }
            // Native applied quiet, then the owner chose to watch again in the
            // float. Both events may deliver the latest snapshot before the RPC reply.
            generation++;
            await messenger.handlePlatformMessage(states.name,
                const StandardMethodCodec().encodeSuccessEnvelope(snapshot(cost: 5.5, mute: op == 'pause' ? 1 : 0)), (_) {});
            await tester.pump();
            if (!failedRestore) {
              expect(quiet(), isTrue, reason: 'the later generation alone cannot confirm which command ran');
            }
          } else if (op == 'pause') {
            await observer.configure(enabled: true);
          } else {
            await observer.unmute();
          }
          outstanding.last.complete(oldReply);
          await tester.pump(const Duration(seconds: 2));
          expect(observer.state.value['enabled'], isTrue);
          expect(observer.state.value['muted_until_ms'], external && op == 'pause' ? 1 : 0);
          expect(captures, 1);
          if (external) expect(observer.state.value['today_estimated_cny'], 5.5);
        } finally {
          if (!get.isCompleted) get.complete(snapshot());
          if (!earlierUnmute.isCompleted) earlierUnmute.complete(snapshot());
          for (final reply in outstanding) {
            if (!reply.isCompleted) reply.complete(snapshot());
          }
          observer.dispose();
          await tester.pump();
          agent.dispose();
          messenger.setMockMethodCallHandler(phone, null);
          messenger.setMockMethodCallHandler(states, null);
        }
      });
    }
  }

  for (final (words, op) in [('别看了', 'pause'), ('先别吵', 'mute')]) {
    for (final (applied, manual, overlaps, failsAgain) in [
      (false, false, false, false), (true, false, false, false),
      (false, true, false, false), (true, true, false, false),
      (false, false, true, false), (false, true, true, false), (false, true, true, true),
    ]) {
      testWidgets('failed $op: applied=$applied manual=$manual overlaps=$overlaps failsAgain=$failsAgain', (tester) async {
        const phone = MethodChannel('dsh/phone');
        const states = MethodChannel('dsh/companion_screen/state');
        final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
        final replies = <Completer<Map<String, Object?>>>[];
        final reads = <Completer<Map<String, Object?>>>[];
        var generation = 1;
        var captures = 0;
        var probes = 0;
        final deadline = DateTime.now().millisecondsSinceEpoch + 3600000;
        Map<String, Object?> snapshot({bool quiet = false, double cost = 0}) => {
          'enabled': !(quiet && op == 'pause'), 'muted_until_ms': quiet && op == 'mute' ? deadline : 0,
          'generation': generation, 'resident_active': true, 'frequency': 'live',
          'vision_enabled': false, 'today_estimated_cny': cost,
        };
        messenger.setMockMethodCallHandler(states, (_) async => null);
        messenger.setMockMethodCallHandler(phone, (call) async {
          if (call.method == 'companionScreenSample') {
            if ((call.arguments as Map?)?['probe'] == true) {
              probes++;
              return {'status': 'unknown_application'};
            }
            captures++;
            return {'status': 'unknown_application'};
          }
          if (call.method != 'companionScreenState') return null;
          final command = (call.arguments as Map?)?['op'];
          if (command != null && command != op) return snapshot();
          final pending = Completer<Map<String, Object?>>();
          (command == null ? reads : replies).add(pending);
          return pending.future;
        });
        final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
        final observer = CompanionScreenObserver(agent: agent);
        bool quiet() => op == 'pause' ? observer.state.value['enabled'] == false :
            (observer.state.value['muted_until_ms']! as int) > DateTime.now().millisecondsSinceEpoch;
        Future<void> event(Map<String, Object?> state) async {
          await messenger.handlePlatformMessage(states.name, const StandardMethodCodec().encodeSuccessEnvelope(state), (_) {});
          await tester.pump();
        }
        try {
          observer.start();
          await tester.pump();
          agent.onScreenUserText!(words);
          agent.onScreenUserText!(words);
          await tester.pump();
          expect(replies, hasLength(2));
          replies.first.complete({...snapshot(), 'error': 'stale failure'});
          await tester.pump();
          expect(reads, isEmpty, reason: 'an obsolete command cannot decide the current one');
          if (applied) {
            replies.last.completeError(PlatformException(code: 'error'));
          } else {
            replies.last.complete({...snapshot(), 'error': 'command failed'});
          }
          await tester.pump();
          expect(reads, hasLength(1));
          expect(quiet(), isTrue);
          var refreshed = false;
          Future<void>? refresh;
          if (overlaps) {
            generation++;
            if (manual) {
              refresh = observer.refresh().then((_) { refreshed = true; });
              await tester.pump();
            } else {
              await event(snapshot(cost: 4));
            }
            expect(reads, hasLength(1), reason: 'share the first recovery read while it is pending');
          }
          reads.first.completeError(PlatformException(code: 'unavailable'));
          await tester.pump(const Duration(seconds: 2));
          expect(quiet(), isTrue);
          expect(captures, 0);
          expect(probes, 0);
          if (!overlaps) {
            generation++;
            if (manual) {
              refresh = observer.refresh();
              await tester.pump();
            } else {
              await event(snapshot(cost: 4));
              refresh = observer.refresh().then((_) { refreshed = true; });
              await tester.pump();
            }
          }
          expect(reads, hasLength(2));
          expect(refreshed, isFalse, reason: 'settings waits for a usable native snapshot');
          expect(quiet(), isTrue);
          if (failsAgain) {
            reads.last.completeError(PlatformException(code: 'still_unavailable'));
            await refresh!;
            await tester.pump(const Duration(seconds: 2));
            expect(reads, hasLength(2), reason: 'another read needs a new trigger');
            expect(quiet(), isTrue);
            expect(captures, 0);
            expect(probes, 0);
            return;
          }
          final ordered = snapshot(quiet: applied, cost: 5);
          if (!manual) {
            generation++;
            await event(snapshot(quiet: applied, cost: 6));
            expect(reads, hasLength(2), reason: 'coalesce reads for the same failed command');
          }
          reads.last.complete(ordered);
          if (refresh != null) await refresh;
          await tester.pump(const Duration(seconds: 2));
          expect(reads, hasLength(2), reason: 'one native get serves the refresh');
          expect(quiet(), applied);
          expect(observer.state.value['today_estimated_cny'], manual ? 5 : 6);
          expect(captures, applied ? 0 : 1);
          if (applied) {
            generation++;
            await event(snapshot(cost: 7));
            await tester.pump(const Duration(seconds: 2));
            expect(quiet(), isFalse);
            expect(captures, 1, reason: 'a later native watch action can restore a quiet field');
          }
        } finally {
          for (final pending in [...replies, ...reads]) {
            if (!pending.isCompleted) pending.complete(snapshot());
          }
          observer.dispose();
          await tester.pump();
          agent.dispose();
          messenger.setMockMethodCallHandler(phone, null);
          messenger.setMockMethodCallHandler(states, null);
        }
      });
    }
  }

  for (final (words, op) in [('别看了', 'pause'), ('先别吵', 'mute')]) {
    for (final recovery in [true, false]) {
      testWidgets('an earlier read cannot confirm a later $op (other command failed: $recovery)', (tester) async {
        const phone = MethodChannel('dsh/phone');
        const states = MethodChannel('dsh/companion_screen/state');
        final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
        final get = Completer<Map<String, Object?>>();
        final command = Completer<Map<String, Object?>>();
        final deadline = DateTime.now().millisecondsSinceEpoch + 3660000;
        var gets = 0;
        var samples = 0;
        var probes = 0;
        Map<String, Object?> snapshot(int generation, {bool quiet = false}) => {
          'generation': generation, 'resident_active': true, 'frequency': 'live',
          'enabled': !(quiet && op == 'pause'), 'muted_until_ms': quiet && op == 'mute' ? deadline : 0,
          'vision_enabled': false, 'today_estimated_cny': generation.toDouble(),
        };
        messenger.setMockMethodCallHandler(states, (_) async => null);
        messenger.setMockMethodCallHandler(phone, (call) async {
          if (call.method == 'companionScreenSample') {
            if ((call.arguments as Map?)?['probe'] == true) {
              probes++;
              return {'status': 'unknown_application'};
            }
            samples++;
            return {'status': 'unknown_application'};
          }
          if (call.method != 'companionScreenState') return null;
          final operation = (call.arguments as Map?)?['op'];
          if (operation == null) { gets++; return get.future; }
          if (operation == op) return command.future;
          if (operation == 'pause' || operation == 'mute') throw PlatformException(code: 'failed');
          return snapshot(1);
        });
        final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
        final observer = CompanionScreenObserver(agent: agent);
        bool quiet() => op == 'pause' ? observer.state.value['enabled'] == false :
            (observer.state.value['muted_until_ms']! as num) > DateTime.now().millisecondsSinceEpoch;
        Future<void> event(Map<String, Object?> value) async {
          await messenger.handlePlatformMessage(states.name, const StandardMethodCodec().encodeSuccessEnvelope(value), (_) {});
          await tester.pump();
        }
        try {
          observer.start();
          await tester.pump();
          Future<void>? refresh;
          if (recovery) {
            agent.onScreenUserText!(op == 'pause' ? '先别吵' : '别看了');
          } else {
            refresh = observer.refresh();
          }
          await tester.pump();
          expect(gets, 1);
          final readBeforeCommand = snapshot(2, quiet: true);
          final restoredBeforeCommand = snapshot(3);
          agent.onScreenUserText!(words);
          await tester.pump();
          get.complete(readBeforeCommand);
          if (refresh != null) await refresh;
          await tester.pump();
          await event(restoredBeforeCommand);
          await tester.pump(const Duration(seconds: 2));
          expect(quiet(), isTrue);
          expect(samples, 0);
          expect(probes, 0);
          expect(observer.state.value['today_estimated_cny'], 3);
          command.complete(snapshot(4, quiet: true));
          await tester.pump();
          await event(snapshot(5));
          await tester.pump(const Duration(seconds: 2));
          expect(quiet(), isFalse);
          expect(samples, 1, reason: 'native watching can resume after the current command is confirmed');
          expect(gets, 1);
        } finally {
          if (!command.isCompleted) command.complete(snapshot(4));
          if (!get.isCompleted) get.complete(snapshot(2));
          observer.dispose();
          await tester.pump();
          agent.dispose();
          messenger.setMockMethodCallHandler(phone, null);
          messenger.setMockMethodCallHandler(states, null);
        }
      });
    }
  }

  testWidgets('inactive screen polling backs off, skips vision checks and resumes after wake or restart', (tester) async {
    const phone = MethodChannel('dsh/phone');
    const states = MethodChannel('dsh/companion_screen/state');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var resident = false;
    var enabled = true;
    var generation = 0;
    var sampleStatus = 'inactive';
    var samples = 0;
    var visionChecks = 0;
    messenger.setMockMethodCallHandler(states, (_) async => null);
    messenger.setMockMethodCallHandler(phone, (call) async {
      final args = call.arguments as Map?;
      if (call.method == 'companionScreenState') {
        if (args?['op'] == 'resident') {
          resident = args?['active'] == true;
          generation++;
        }
        if (args?['op'] == 'configure' && args?['enabled'] is bool) {
          enabled = args!['enabled'] as bool;
          generation++;
        }
        return {
          'enabled': enabled,
          'resident_active': resident,
          'generation': generation,
          'frequency': 'live',
          'vision_enabled': true,
          'image_capture_supported': true,
        };
      }
      if (call.method == 'companionScreenSample') {
        samples++;
        return {'status': sampleStatus};
      }
      return null;
    });
    // No widgets, room, Host or model are opened. The real Observer uses fake
    // timer time; its bare Agent makes each vision refresh report unavailable.
    final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
    final observer = CompanionScreenObserver(agent: agent);
    observer.state.addListener(() {
      if (observer.state.value['vision_status'] == 'unavailable') visionChecks++;
    });
    try {
      observer.start();
      await tester.pump();
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 1);
      expect(visionChecks, 1, reason: 'the first probe has not learned that native is inactive yet');
      await tester.pump(const Duration(seconds: 10));
      expect(samples, 1, reason: 'inactive must not keep the normal two-second polling cadence');
      expect(visionChecks, 1);

      agent.onScreenRouteChanged?.call();
      await tester.pump();
      await observer.refresh();
      expect(observer.state.value['vision_status'], 'unchecked');
      expect(visionChecks, 1, reason: 'route changes and explicit refresh also respect known inactivity');

      sampleStatus = 'unknown_application';
      await tester.pump(const Duration(seconds: 20));
      expect(samples, 2, reason: 'the next 30-second text probe detects waking');
      expect(visionChecks, 1);
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 3, reason: 'a non-inactive reply restores normal polling');
      expect(visionChecks, 2);

      sampleStatus = 'inactive';
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 4);
      observer.stop();
      await tester.pump();
      await tester.pump(const Duration(seconds: 30));
      expect(samples, 4);
      sampleStatus = 'unknown_application';
      observer.start();
      await tester.pump();
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 5, reason: 'a new resident start does not inherit the old inactive delay');

      sampleStatus = 'inactive';
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 6);
      await observer.configure(enabled: false);
      await tester.pump(const Duration(seconds: 30));
      expect(samples, 6);
      sampleStatus = 'unknown_application';
      await observer.configure(enabled: true);
      await tester.pump(const Duration(seconds: 2));
      expect(samples, 7, reason: 'switching watching back on starts with the normal cadence');

      observer.setReducedPower(true);
      sampleStatus = 'inactive';
      await tester.pump(const Duration(seconds: 4));
      expect(samples, 8);
      await tester.pump(const Duration(seconds: 10));
      expect(samples, 8, reason: 'reduced power also uses the inactive backoff');
      sampleStatus = 'unknown_application';
      await tester.pump(const Duration(seconds: 20));
      expect(samples, 9);
      await tester.pump(const Duration(seconds: 3));
      expect(samples, 9);
      await tester.pump(const Duration(seconds: 1));
      expect(samples, 10, reason: 'waking restores the existing four-second reduced-power cadence');

      observer.dispose();
      await tester.pump();
      await tester.pump(const Duration(seconds: 60));
      expect(samples, 10, reason: 'disposing leaves no polling timer behind');
    } finally {
      observer.dispose();
      await tester.pump();
      agent.dispose();
      messenger.setMockMethodCallHandler(phone, null);
      messenger.setMockMethodCallHandler(states, null);
    }
  });

  for (final blocked in ['unchanged', 'protected', 'phone_busy']) {
    testWidgets('active $blocked capture backs off, then recovers and cancels its retry', (tester) async {
      const phone = MethodChannel('dsh/phone');
      const states = MethodChannel('dsh/companion_screen/state');
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      var resident = false;
      var generation = 0;
      var status = blocked;
      var captures = 0;
      var visionAttempts = 0;
      messenger.setMockMethodCallHandler(states, (_) async => null);
      messenger.setMockMethodCallHandler(phone, (call) async {
        final args = call.arguments as Map?;
        if (call.method == 'companionScreenState') {
          if (args?['op'] == 'resident') {
            resident = args?['active'] == true;
            generation++;
          }
          return {'enabled': true, 'resident_active': resident, 'generation': generation,
            'frequency': 'live', 'vision_enabled': true, 'image_capture_supported': true};
        }
        if (call.method == 'companionScreenSample') {
          captures++;
          return {'status': status};
        }
        return null;
      });
      final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
      final observer = CompanionScreenObserver(agent: agent);
      // The bare Agent has no live image route. This counts the observable
      // capability preflight, not an HTTP GET or a device capture.
      observer.state.addListener(() {
        if (observer.state.value['vision_status'] == 'unavailable') visionAttempts++;
      });
      Future<void> advance(int seconds) async {
        for (var second = 0; second < seconds; second++) {
          await tester.pump(const Duration(seconds: 1));
        }
      }
      try {
        observer.start();
        await tester.pump();
        await advance(2);
        expect(captures, 1);
        expect(visionAttempts, 1);
        await advance(2);
        expect(captures, 1, reason: 'a known blocked capture is not retried at the next two-second tick');
        expect(visionAttempts, 1, reason: 'backoff precedes capability discovery as well as capture');
        await advance(60);
        expect(captures, inInclusiveRange(3, 7), reason: 'retry is bounded but still discovers recovery');
        expect(visionAttempts, captures);

        // A real native generation change retires the old retry. An active
        // non-backoff response then retains the ordinary polling cadence.
        final before = captures;
        generation++;
        status = 'unknown_application';
        await observer.refresh();
        await advance(2);
        expect(captures, before + 1);
        await advance(2);
        expect(captures, before + 2);
        status = blocked;
        await advance(2);
        final stopped = captures;
        observer.stop();
        await tester.pump();
        await advance(60);
        expect(captures, stopped, reason: 'a pending retry cannot capture after stop');
        observer.start();
        await tester.pump();
        await advance(2);
        expect(captures, stopped + 1, reason: 'a new resident does not inherit the previous backoff');
        observer.dispose();
        await tester.pump();
        await advance(60);
        expect(captures, stopped + 1);
      } finally {
        observer.dispose();
        await tester.pump();
        agent.dispose();
        messenger.setMockMethodCallHandler(phone, null);
        messenger.setMockMethodCallHandler(states, null);
      }
    });
  }

  test('observer leaves a changed native sample until the next glance', () async {
    TestWidgetsFlutterBinding.ensureInitialized();
    const phone = MethodChannel('dsh/phone');
    const states = MethodChannel('dsh/companion_screen/state');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final elapsed = Stopwatch()..start();
    final firstValidated = Completer<void>();
    var resident = false;
    var page = 'A';
    String? consumed;
    int? aSampleAt;
    var aPermitted = false;
    int? bFirstAt;
    messenger.setMockMethodCallHandler(states, (_) async => null);
    messenger.setMockMethodCallHandler(phone, (call) async {
      final args = call.arguments as Map?;
      if (call.method == 'companionScreenState') {
        if (args?['op'] == 'resident') resident = args?['active'] == true;
        if (args?['op'] == 'permit' && args?['tier'] == 'cheap' && args?['sample_id'] == 'sample-A') {
          aPermitted = true;
        }
        return {
          'enabled': true,
          'resident_active': resident,
          'generation': 1,
          'frequency': 'live',
          'vision_enabled': false,
          if (args?['op'] == 'permit') 'allowed': true,
        };
      }
      if (call.method == 'companionScreenSample') {
        if (args?['validate'] != null) {
          if (args?['validate'] == 'sample-A' && aPermitted && !firstValidated.isCompleted) {
            firstValidated.complete();
          }
          return {'status': 'valid'};
        }
        // The native sampler consumes a change on capture, before Dart decides
        // whether to classify it. A stable page stays unchanged for 60 seconds.
        final at = elapsed.elapsedMilliseconds;
        if (page == consumed) return {'status': 'unchanged'};
        consumed = page;
        if (page == 'A') aSampleAt ??= at;
        if (page == 'B') bFirstAt ??= at;
        return {
          'status': 'observed',
          'sample_id': 'sample-$page',
          'text': 'Page $page',
          'package_name': 'test.reader',
          'observed_at_ms': DateTime.now().millisecondsSinceEpoch,
          'capture_method': 'tree',
          'busy': false,
        };
      }
      return null;
    });
    // No room is attached: the real classifier returns null. Only Observer's
    // native sampling admission is under test; no model or database is opened.
    final agent = CompanionAgent(client: http.Client.new, apiKey: () => '');
    final observer = CompanionScreenObserver(agent: agent);
    try {
      observer.start();
      await firstValidated.future.timeout(const Duration(seconds: 5));
      // The immediate validation/classifier continuations finish this cycle
      // before B replaces A. This is a plain test, with actual elapsed time.
      await Future<void>.delayed(Duration.zero);
      expect(aSampleAt, isNotNull);
      page = 'B';
      await Future<void>.delayed(const Duration(seconds: 3));
      expect(
        elapsed.elapsedMilliseconds - aSampleAt!,
        lessThan(5000),
        reason: 'a long process pause must not skip the cooldown being tested',
      );
      // Both versions reach this endpoint; do not wait for a fixed-only event.
      // Eight seconds leaves a full 2-second tick beyond the 5-second cadence.
      await Future<void>.delayed(const Duration(seconds: 5));
      expect(elapsed.elapsedMilliseconds - aSampleAt!, lessThan(60000));
      expect(bFirstAt, isNotNull);
      // A's sample precedes the product's cheap timestamp. Independent whole-
      // millisecond clock reads allow only this 1 ms of truncation at the edge.
      expect(bFirstAt! - aSampleAt!, greaterThanOrEqualTo(4999));
    } finally {
      observer.dispose();
      await Future<void>.delayed(Duration.zero);
      agent.dispose();
      messenger.setMockMethodCallHandler(phone, null);
      messenger.setMockMethodCallHandler(states, null);
      elapsed.stop();
    }
  });
}
