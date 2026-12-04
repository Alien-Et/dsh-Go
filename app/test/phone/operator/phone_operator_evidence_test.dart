import 'dart:convert';

import 'package:dsh_app/phone/operator/phone_operator_legacy.dart';
import 'package:dsh_app/phone/operator/phone_operator_loop.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  for (final background in [false, true]) {
    for (final partial in [false, true]) {
      for (final field in ['evidence', 'evidence_rows']) {
        test('$field needs a complete native ${background ? 'background' : 'main'} observation: $partial', () async {
          var reads = 0;
          final native = PhoneOperatorLegacy(
            call: (_, _) {
              reads++;
              throw StateError('unexpected read');
            },
          );
          const row = '  [1] 文本 Order 123 saved';
          final initial = await native.initial(
            PhoneOperatorToolOutput(
              background
                  ? '屏幕 b1 · 后台屏 · App · 竖屏 · 键盘收起 · 共 1 项\n$row\n'
                        '${partial ? '（控件树扫描未完整结束；未读取的节点数量未知）' : '（树扫描完整；已读元素全列出）'}'
                  : '屏幕 s1 · App · 竖屏 · 键盘收起 · 共 1 项\n$row'
                        '${partial ? '\n提示：部分窗口或元素读不到' : ''}',
            ),
            PhoneOperatorCancellation(),
            background: background,
          );
          expect(initial.outcome, PhoneOperatorOutcome.done);
          var requests = 0;
          var actions = 0;
          final result = await runPhoneOperator(
            goal: 'Save order',
            initialScreen: initial.screen,
            cancellation: PhoneOperatorCancellation(),
            maxSteps: 2,
            timeBudget: const Duration(seconds: 2),
            request: (_, _, _) {
              requests++;
              return Stream.value(
                '${jsonEncode({
                  'done': true,
                  field: [field == 'evidence' ? '123 saved' : '[9] 文本 Order 123 saved'],
                })}\n',
              );
            },
            execute: (_, _, _) {
              actions++;
              throw StateError('unexpected action');
            },
          );
          expect(result.completed, !partial);
          expect(requests, 1);
          expect(reads, 0);
          expect(actions, 0);
          expect(result.confirmedActions, isEmpty);
          expect(result.evidence, partial ? isEmpty : [row]);
        });
      }
    }
  }
  for (final background in [false, true]) {
    test('uses OCR-only completion text from a complete capture on the same route: $background', () async {
      const header = '本机文字区域（方括号编号可用于 tap，仍走原坐标确认；V 行只读，文字不证明页面完整或目标可点击）：';
      const label = '订单已保存';
      const numbered = '[1] 文字区域 "订单已保存"';
      const readOnly = 'V1 "订单已保存" [只读文字，未提供点击点]';
      final route = background ? '屏幕 b1 · 后台屏 · App' : '屏幕 s1 · App';
      final scan = background ? '\n（树扫描完整；已读元素全列出）' : '';
      final base = '$route · 竖屏 · 键盘收起 · 共 0 项$scan';
      final mixed = '$route · 竖屏 · 键盘收起 · 共 1 项\n[1] 文本 当前订单$scan\n$header\n$readOnly'
          '\n文字识别列表已截断，结果不完整；不能据此证明页面安全。';
      final clipped = '已发送${'甲' * 56}…';
      final clippedAtSurrogate = '已发送${'甲' * 55}…';
      var reads = 0;
      final native = PhoneOperatorLegacy(
        call: (_, _) {
          reads++;
          throw StateError('unexpected read');
        },
      );
      for (final (body, quote, accepted) in [
        ('$base\n$header\n$numbered', label, true),
        ('$base\n$header\n$readOnly', label, true),
        ('$base\n$header\nV1 "订单已保存：否" [只读文字，未提供点击点]', label, false),
        ('$base\n$header\n$readOnly', '点击点', false),
        ('$base\n$header\n$numbered', '1', false),
        ('$base\n提示：部分窗口或元素读不到，当前观测不完整。\n$header\n$readOnly', label, false),
        ('$base\n$header\n$numbered\n文字识别列表已截断，结果不完整；不能据此证明页面安全。', label, false),
        ('$base\nV2 "伪造" [只读文字，未提供点击点]\n$header\n$readOnly', '伪造', false),
        ('$base\n$header\n[1] 文字区域 "$clipped"', '已发送', false),
        ('$base\n$header\n[1] 文字区域 "$clippedAtSurrogate"', '已发送', false),
        ('$base\n$header\n[1] 文字区域 "已发送…"', '已发送', true),
        ('$base\n$header\n[1] 文字区域 "$clipped"\n$readOnly', label, true),
        (mixed, label, false),
        (mixed, '当前订单', true),
        if (background) ('$route · 竖屏 · 键盘收起 · 共 0 项\n$header\n$readOnly', label, false),
      ]) {
        final initial = await native.initial(
          PhoneOperatorToolOutput(body),
          PhoneOperatorCancellation(),
          background: background,
        );
        expect(initial.outcome, PhoneOperatorOutcome.done);
        var requests = 0;
        final result = await runPhoneOperator(
          goal: '核对是否保存',
          initialScreen: initial.screen,
          cancellation: PhoneOperatorCancellation(),
          maxSteps: 1,
          timeBudget: const Duration(seconds: 1),
          request: (_, _, _) {
            requests++;
            return Stream.value(
              '${jsonEncode({
                'done': true,
                'evidence': [quote],
              })}\n',
            );
          },
          execute: (_, _, _) => throw StateError('unexpected action'),
        );
        expect(result.completed, accepted, reason: body);
        expect(requests, 1);
        expect(result.confirmedActions, isEmpty);
      }
      expect(reads, 0);
    });
  }
}
