import 'package:flick/core/theme/lokal_appearance.dart';
import 'package:flick/widgets/lokal/lokal_rotating_cd.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  Widget host({required bool spinning, bool reducedMotion = false}) =>
      MaterialApp(
        home: MediaQuery(
          data: MediaQueryData(disableAnimations: reducedMotion),
          child: Center(
            child: SizedBox(
              width: 316,
              height: 316,
              child: LokalRotatingCd(
                spinning: spinning,
                child: const ColoredBox(color: Colors.indigo),
              ),
            ),
          ),
        ),
      );

  double turns(WidgetTester tester) =>
      tester.widget<RotationTransition>(find.byType(RotationTransition))
          .turns
          .value;

  testWidgets('turns while playing and keeps its angle when paused', (
    tester,
  ) async {
    await tester.pumpWidget(host(spinning: true));
    await tester.pump(const Duration(seconds: 3));
    final moving = turns(tester);
    expect(moving, greaterThan(0));

    await tester.pumpWidget(host(spinning: false));
    await tester.pump();
    final paused = turns(tester);
    await tester.pump(const Duration(seconds: 3));
    expect(turns(tester), paused, reason: 'a paused disc must hold its angle');
    expect(tester.hasRunningAnimations, isFalse);
  });

  testWidgets('does not spin when the system asks for reduced motion', (
    tester,
  ) async {
    await tester.pumpWidget(host(spinning: true, reducedMotion: true));
    await tester.pump(const Duration(seconds: 3));
    expect(turns(tester), 0);
    expect(tester.hasRunningAnimations, isFalse);
  });

  test('the Rotating CD setting persists and defaults off', () {
    expect(const LokalAppearance().rotatingCd, isFalse);
    final on = const LokalAppearance().copyWith(rotatingCd: true);
    expect(LokalAppearance.fromJson(on.toJson()).rotatingCd, isTrue);
    expect(LokalAppearance.fromJson(const {}).rotatingCd, isFalse);
  });
}
