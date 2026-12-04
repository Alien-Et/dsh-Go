import 'dart:convert';

import 'package:dsh_app/phone/operator/phone_operator_context.dart';
import 'package:dsh_app/phone/operator/phone_operator_legacy.dart';
import 'package:dsh_app/phone/operator/phone_operator_loop.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  for (final (status, fragment, accepted) in [
    ('Payment unsuccessful', 'successful', false),
    ('Payment processed unsuccessfully', 'successfully', false),
    ('Payment successful', 'successful', true),
    ('Order No. 123 saved', '123 saved', true),
    ('Order No. 123 sent: no', '123 sent', false),
    ('Sent: no. 123', 'Sent', false),
    ('订单取消成功', '成功', false),
  ]) {
    test('completion evidence respects the status in "$status"', () {
      final row = '[1] 文本 $status';
      final screen = PhoneOperatorScreen('屏幕 s1 · App\n$row');
      expect(screen.verifyEvidence([fragment]), accepted ? [row] : isNull);
      expect(screen.verifyEvidence([row]), accepted ? [row] : isNull);
      expect(screen.verifyEvidenceRows(['[9] 文本 $status']), accepted ? [row] : isNull);
    });
  }

  for (final background in [false, true]) {
    test('a native label clipped at the formatter limit cannot confirm a status: $background', () {
      final route = background ? '屏幕 b1 · 后台屏 · App' : '屏幕 s1 · App';
      for (final (label, accepted) in [
        ('Saved${'x' * 54}…', false),
        ('Saved${'x' * 53}…', false),
        ('Saved…', true),
      ]) {
        final row = '[1] 文本 $label';
        final screen = PhoneOperatorScreen('$route\n$row');
        expect(screen.verifyEvidence(['Saved']), accepted ? [row] : isNull);
        expect(screen.verifyEvidenceRows(['[8] 文本 $label']), accepted ? [row] : isNull);
      }
      const next = '[2] 文本 Saved in full';
      final first = '[1] 文本 Saved${'x' * 54}…';
      expect(PhoneOperatorScreen('$route\n$first\n$next').verifyEvidence(['Saved']), [next]);
    });
  }

  test('background redaction can shorten a previously clipped native label', () {
    // The native producer caps 6 prefix + 19 card + 34 suffix units, then masks the card.
    final row = '[1] 文本 Saved «银行卡 ****1234»${'x' * 34}…';
    final screen = PhoneOperatorScreen('屏幕 b1 · 后台屏 · App\n$row');
    expect(screen.verifyEvidence(['Saved']), isNull);
    const intact = '[2] 文本 Saved «银行卡 ****1234»';
    expect(PhoneOperatorScreen('屏幕 b1 · 后台屏 · App\n$intact').verifyEvidence(['Saved']), [intact]);
  });

  test('legacy unquoted controls separate evidence from an arbitrary state description', () {
    const ordinary = '[1] 按钮 Order saved · Ready';
    final normal = PhoneOperatorScreen('屏幕 s1 · App\n$ordinary');
    expect(normal.verifyEvidence(['saved']), [ordinary]);
    expect(normal.verifyEvidence(['Ready']), isNull);
    const empty = '[1] 按钮 · Ready';
    expect(PhoneOperatorScreen('屏幕 s1 · App\n$empty').verifyEvidence([empty]), isNull);
    final clipped = '[1] 按钮 Saved${'x' * 54}… · Ready';
    final ambiguous = '[1] 按钮 Saved · ${'x' * 51}… · Ready';
    for (final row in [clipped, ambiguous]) {
      final screen = PhoneOperatorScreen('屏幕 s1 · App\n$row');
      expect(screen.verifyEvidence(['Saved']), isNull);
      expect(screen.verifyEvidence([row]), isNull);
      expect(screen.verifyEvidenceRows([row]), isNull);
    }
    const input = '[1] 输入框 Name "Saved · Trip" 已聚焦';
    expect(PhoneOperatorScreen('屏幕 s1 · App\n$input').verifyEvidence(['Saved · Trip']), [input]);
  });

  test('background state words cannot supply a completion quote', () {
    const row = '[1] 列表 Orders（已选，可滚动） @[12,34,56,78]';
    final screen = PhoneOperatorScreen('屏幕 b1 · 后台屏 · App\n$row');
    expect(screen.verifyEvidence(['可滚动']), isNull);
    expect(screen.verifyEvidence(['Orders']), [row]);
    expect(screen.verifyEvidence(['12']), isNull);
    const literal = '[2] 文本 Orders（新订单）';
    expect(PhoneOperatorScreen('屏幕 b2 · 后台屏 · App\n$literal').verifyEvidence(['新订单']), [literal]);
  });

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
}
