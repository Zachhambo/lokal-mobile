import 'dart:math' as math;
import 'package:flick/models/song.dart';
import 'package:flick/features/player/widgets/full_player_library_action.dart';
import 'dart:ui' as ui;

import 'package:flick/core/theme/app_theme.dart';
import 'package:flick/core/constants/app_constants.dart';
import 'package:flick/features/player/widgets/full_player_header.dart';
import 'package:flick/widgets/lokal/lokal_glass.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() => SharedPreferences.setMockInitialValues({}));
  const song = Song(
    id: 'fixture', title: 'Song', artist: 'Artist',
    fileType: 'FLAC', duration: Duration(minutes: 3),
  );
  Widget header(bool bright, {bool reducedMotion = false, bool inLibrary = false}) => ProviderScope(
    overrides: [fullPlayerInLibraryProvider.overrideWith((ref, song) async => inLibrary)],
    child: MaterialApp(
    theme: AppTheme.darkTheme,
    home: MediaQuery(
      data: MediaQueryData(disableAnimations: reducedMotion),
      child: Scaffold(
        body: FullPlayerHeader(
          deviceLabel: 'Speaker',
          outputIcon: LucideIcons.speaker,
          song: song,
          brightArtwork: bright,
          albumTitle: 'Album',
          onClose: () {},
          onOutput: () {},
          onMore: () {},
        ),
      ),
    ),
    ),
  );
  Color ink(WidgetTester tester) =>
      tester.widget<Text>(find.text('Album')).style!.color!;
  void expectGlyphsMatch(WidgetTester tester, Color color) {
    for (final glyph in [
      LucideIcons.chevronDown,
      LucideIcons.speaker,
      Icons.download_rounded,
      Icons.more_vert,
    ]) {
      expect(tester.widget<Icon>(find.byIcon(glyph)).color, color);
    }
  }

  testWidgets('header text blends between contrast colors in both directions', (
    tester,
  ) async {
    await tester.pumpWidget(header(false));
    final light = ink(tester);
    await tester.pumpWidget(header(true));
    expect(ink(tester), light, reason: 'the first changed frame must not snap');
    await tester.pump(AppConstants.animationVerySlow ~/ 2);
    final middle = ink(tester);
    expect(middle, isNot(light));
    expectGlyphsMatch(tester, middle);
    await tester.pumpAndSettle();
    final dark = ink(tester);
    expect(middle, isNot(dark));
    expect(dark.computeLuminance(), lessThan(light.computeLuminance()));

    await tester.pumpWidget(header(false));
    expect(ink(tester), dark);
    await tester.pump(AppConstants.animationVerySlow ~/ 2);
    expect(ink(tester), isNot(dark));
    expect(ink(tester), isNot(light));
    expectGlyphsMatch(tester, ink(tester));
    await tester.pumpAndSettle();
    expect(ink(tester), light);
  });

  testWidgets('rapid song changes retarget from the current text color', (
    tester,
  ) async {
    await tester.pumpWidget(header(false));
    final light = ink(tester);
    await tester.pumpWidget(header(true));
    await tester.pump(AppConstants.animationVerySlow ~/ 2);
    final middle = ink(tester);
    await tester.pumpWidget(header(false));
    expect(ink(tester), middle);
    await tester.pump(AppConstants.animationVerySlow ~/ 2);
    expect(
      ink(tester).computeLuminance(),
      greaterThan(middle.computeLuminance()),
    );
    await tester.pumpAndSettle();
    expect(ink(tester), light);
  });

  testWidgets('library check uses the same neutral artwork ink as the other controls', (tester) async {
    for (final bright in [false, true]) {
      await tester.pumpWidget(header(bright, inLibrary: true));
      await tester.pumpAndSettle();
      final check = tester.widget<Icon>(find.byIcon(Icons.check_rounded));
      expect(check.color, ink(tester));
      expect(find.byIcon(LucideIcons.cast), findsNothing);
      expect(find.byIcon(Icons.download_rounded), findsNothing);
    }
  });

  testWidgets('reduced motion updates header text without animating', (
    tester,
  ) async {
    await tester.pumpWidget(header(false, reducedMotion: true));
    final light = ink(tester);
    await tester.pumpWidget(header(true, reducedMotion: true));
    await tester.pump();
    expect(ink(tester), isNot(light));
    expect(tester.hasRunningAnimations, isFalse);
    expectGlyphsMatch(tester, ink(tester));
  });

  for (final platform in [TargetPlatform.android, TargetPlatform.iOS]) {
    for (final scale in [1.0, 2.0]) {
      testWidgets(
        '$platform header stays readable and tappable on bright covers at $scale text',
        (tester) async {
          const name = 'Google Pixel Tablet Living Room';
          const album = 'Greatest Hits of the Very Long Album Name';
          final boundary = GlobalKey(), calls = <String>[];
          final cover = ValueNotifier<Color>(Colors.white);
          final semantics = tester.ensureSemantics();
          await tester.pumpWidget(
            ProviderScope(
              overrides: [
                fullPlayerInLibraryProvider.overrideWith((ref, song) async => false),
              ],
              child: MaterialApp(
                theme: AppTheme.darkTheme.copyWith(platform: platform),
                home: MediaQuery(
                  data: MediaQueryData(textScaler: TextScaler.linear(scale)),
                  child: Scaffold(
                    body: Center(
                      child: RepaintBoundary(
                        key: boundary,
                        child: SizedBox(
                          width: 320,
                          height: 58,
                          child: Stack(
                            fit: StackFit.expand,
                            children: [
                              ValueListenableBuilder<Color>(
                                valueListenable: cover,
                                builder: (_, value, __) => Stack(
                                  fit: StackFit.expand,
                                  children: [
                                    ColoredBox(color: value),
                                    FullPlayerHeader(
                                      deviceLabel: name,
                                      outputIcon: LucideIcons.speaker,
                                      song: song,
                                      brightArtwork:
                                          value.computeLuminance() >= .18,
                                      albumTitle: album,
                                      onAlbumTap: () => calls.add('album'),
                                      onClose: () => calls.add('close'),
                                      onOutput: () => calls.add('output'),
                                      onMore: () => calls.add('more'),
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          );
          await tester.pumpAndSettle();
          final pill = find.ancestor(
            of: find.byIcon(LucideIcons.speaker),
            matching: find.byType(BackdropFilter),
          );
          final more = find.ancestor(
            of: find.byIcon(Icons.more_vert),
            matching: find.byType(BackdropFilter),
          );
          final pillRect = tester.getRect(pill),
              moreRect = tester.getRect(more);
          final closeRect = tester.getRect(
            find.ancestor(
              of: find.byIcon(LucideIcons.chevronDown),
              matching: find.byType(BackdropFilter),
            ),
          );
          final labelRect = tester.getRect(find.text(album));
          expect(
            labelRect.left,
            greaterThan(closeRect.right),
            reason: 'the context label sits between minimize and output',
          );
          expect(labelRect.right, lessThan(pillRect.left));
          expect(
            pillRect.right,
            lessThan(tester.getRect(find.byIcon(Icons.download_rounded)).left),
          );
          expect(
            tester.getRect(find.byType(FullPlayerHeader)).height,
            greaterThanOrEqualTo(58),
          );
          // Dark artwork stays light-on-dark; bright artwork becomes dark
          // ink over transparent frost rather than opaque black buttons.
          expect(find.byType(LokalGlass), findsNothing);
          expect(find.byType(LokalLensBackdrop), findsNothing);
          expect(find.byType(BackdropFilter), findsNWidgets(4));
          for (final color in [
            Colors.white,
            Colors.yellow,
            Colors.cyan,
            Colors.teal,
            Colors.blueGrey,
            Colors.black,
            const Color(0xFF122A47),
          ]) {
            cover.value = color;
            await tester.pumpAndSettle();
            await tester.runAsync(() async {
              final render =
                  boundary.currentContext!.findRenderObject()
                      as RenderRepaintBoundary;
              final image = await render.toImage();
              final bytes = (await image.toByteData(
                format: ui.ImageByteFormat.rawRgba,
              ))!;
              for (final rect in [pillRect, moreRect]) {
                final point = render.globalToLocal(
                  Offset(rect.left + 6, rect.center.dy),
                );
                final offset =
                    (point.dy.floor() * image.width + point.dx.floor()) * 4;
                final backing = Color.fromARGB(
                  255,
                  bytes.getUint8(offset),
                  bytes.getUint8(offset + 1),
                  bytes.getUint8(offset + 2),
                );
                final ink = tester
                    .widget<Icon>(find.byIcon(Icons.download_rounded))
                    .color!;
                final top = math.max(
                  ink.computeLuminance(),
                  backing.computeLuminance(),
                );
                final bottom = math.min(
                  ink.computeLuminance(),
                  backing.computeLuminance(),
                );
                final contrast = (top + .05) / (bottom + .05);
                if (color == Colors.white) {
                  expect(
                    backing.computeLuminance(),
                    greaterThan(.70),
                    reason: 'frost must show bright artwork, not a black scrim',
                  );
                }
                expect(
                  contrast,
                  greaterThan(4.5),
                  reason:
                      'contrast on $color / $rect: ink=$ink, '
                      'backing=$backing, at=$point',
                );
              }
              image.dispose();
            });
          }
          await tester.tap(find.byIcon(LucideIcons.chevronDown));
          await tester.tap(find.byIcon(LucideIcons.speaker));
          await tester.tap(find.text(album));
          await tester.tap(find.byIcon(Icons.more_vert));
          expect(calls, ['close', 'output', 'album', 'more']);
          expect(find.bySemanticsLabel('More options'), findsOneWidget);
          expect(find.bySemanticsLabel('Minimize player'), findsOneWidget);
          expect(find.bySemanticsLabel(name), findsOneWidget);
          expect(tester.takeException(), isNull);
          await tester.pumpWidget(const SizedBox.shrink());
          cover.dispose();
          semantics.dispose();
        },
      );
    }
  }
}
