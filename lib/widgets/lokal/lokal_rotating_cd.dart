import 'dart:math' as math;

import 'package:flutter/material.dart';

/// The full-player cover presented as a slowly spinning optical disc.
///
/// The printed [child] artwork is cropped to a circle and overlaid with an
/// iridescent polycarbonate sheen, fine data-track rings, a brushed clamp
/// ring, a hub collar and a spindle hole. One revolution takes [period]
/// (11 seconds, as in the Lokal Native design).
///
/// Spinning follows [spinning] and stops, keeping its angle, when playback
/// pauses or the system asks for reduced motion. The disc is rendered into its
/// own layer, so each frame only rotates a cached texture.
class LokalRotatingCd extends StatefulWidget {
  const LokalRotatingCd({
    super.key,
    required this.child,
    required this.spinning,
    this.period = const Duration(seconds: 11),
  });

  /// The cover art. It is cropped to a circle, so it should be square.
  final Widget child;

  /// Whether the disc should currently turn.
  final bool spinning;

  /// Time for one full revolution.
  final Duration period;

  @override
  State<LokalRotatingCd> createState() => _LokalRotatingCdState();
}

class _LokalRotatingCdState extends State<LokalRotatingCd>
    with SingleTickerProviderStateMixin {
  late final AnimationController _spin = AnimationController(
    vsync: this,
    duration: widget.period,
  );
  bool _reduceMotion = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _reduceMotion = MediaQuery.disableAnimationsOf(context);
    _sync();
  }

  @override
  void didUpdateWidget(LokalRotatingCd oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.period != widget.period) _spin.duration = widget.period;
    _sync();
  }

  void _sync() {
    final shouldSpin = widget.spinning && !_reduceMotion;
    if (shouldSpin && !_spin.isAnimating) {
      // repeat() continues from the current angle, so a pause never snaps.
      _spin.repeat();
    } else if (!shouldSpin && _spin.isAnimating) {
      _spin.stop();
    }
  }

  @override
  void dispose() {
    _spin.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => DecoratedBox(
    // Static, so the large soft shadow is painted once rather than per frame.
    decoration: const BoxDecoration(
      shape: BoxShape.circle,
      boxShadow: [
        BoxShadow(
          color: Color(0x94000000),
          blurRadius: 66,
          offset: Offset(0, 28),
        ),
      ],
    ),
    child: RotationTransition(
      turns: _spin,
      child: RepaintBoundary(
        child: Stack(
          fit: StackFit.expand,
          children: [
            ClipOval(child: widget.child),
            const IgnorePointer(
              child: CustomPaint(painter: _CdFacePainter()),
            ),
          ],
        ),
      ),
    ),
  );
}

class _CdFacePainter extends CustomPainter {
  const _CdFacePainter();

  @override
  void paint(Canvas canvas, Size size) {
    final side = size.shortestSide;
    final center = size.center(Offset.zero);
    final radius = side / 2;
    final disc = Rect.fromCircle(center: center, radius: radius);
    // Everything is proportional to a 316 dp disc, the reference size.
    final unit = side / 316;

    // Iridescent polycarbonate sheen. A CSS conic gradient starts at 12
    // o'clock; a Flutter sweep starts at 3 o'clock, hence the extra -90°.
    canvas.drawCircle(
      center,
      radius,
      Paint()
        ..shader = SweepGradient(
          transform: GradientRotation((25 - 90) * math.pi / 180),
          colors: [
            Color.fromRGBO(255, 255, 255, .22),
            Color.fromRGBO(130, 210, 255, .14),
            Color.fromRGBO(255, 130, 220, .12),
            Color.fromRGBO(255, 255, 255, .02),
            Color.fromRGBO(255, 255, 255, .24),
            Color.fromRGBO(140, 255, 210, .14),
            Color.fromRGBO(255, 220, 140, .12),
            Color.fromRGBO(255, 255, 255, .03),
            Color.fromRGBO(255, 255, 255, .22),
          ],
          stops: const [
            0,
            38 / 360,
            72 / 360,
            115 / 360,
            180 / 360,
            222 / 360,
            262 / 360,
            315 / 360,
            1,
          ],
        ).createShader(disc),
    );

    // Fine concentric data-track rings, outside the clamp area.
    final clampRadius = radius * .31;
    final ring = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = math.max(.5, unit)
      ..color = const Color.fromRGBO(255, 255, 255, .035);
    final spacing = math.max(3.0, 7 * unit);
    for (var r = clampRadius + spacing; r < radius - 1; r += spacing) {
      canvas.drawCircle(center, r, ring);
    }

    // Soft inner vignette toward the rim.
    canvas.drawCircle(
      center,
      radius,
      Paint()
        ..shader = const RadialGradient(
          colors: [Color(0x00000000), Color(0x73000000)],
          stops: [.86, 1],
        ).createShader(disc),
    );

    // Bright rim.
    canvas.drawCircle(
      center,
      radius - unit,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2 * unit
        ..color = const Color.fromRGBO(255, 255, 255, .22),
    );

    // Brushed metallic mirror clamp ring.
    final clamp = Rect.fromCircle(center: center, radius: clampRadius);
    canvas.drawCircle(
      center,
      clampRadius + unit,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2 * unit
        ..color = const Color.fromRGBO(0, 0, 0, .28),
    );
    canvas.drawCircle(
      center,
      clampRadius,
      Paint()
        ..shader = const RadialGradient(
          colors: [
            Color.fromRGBO(255, 255, 255, .42),
            Color.fromRGBO(190, 196, 210, .34),
            Color.fromRGBO(255, 255, 255, .14),
            Color.fromRGBO(0, 0, 0, .4),
          ],
          stops: [0, .55, .72, 1],
        ).createShader(clamp),
    );
    canvas.drawCircle(
      center,
      clampRadius - .75 * unit,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.5 * unit
        ..color = const Color.fromRGBO(255, 255, 255, .45),
    );

    // Clear polycarbonate hub collar.
    final collarRadius = clampRadius * .56;
    canvas.drawCircle(
      center,
      collarRadius,
      Paint()..color = const Color.fromRGBO(18, 18, 22, .55),
    );
    canvas.drawCircle(
      center,
      collarRadius - unit,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2 * unit
        ..color = const Color.fromRGBO(255, 255, 255, .32),
    );

    // Centre spindle hole.
    final holeRadius = collarRadius * .64;
    canvas.drawCircle(
      center,
      holeRadius,
      Paint()..color = const Color.fromRGBO(8, 8, 12, .92),
    );
    canvas.drawCircle(
      center,
      holeRadius + .5 * unit,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = unit
        ..color = const Color.fromRGBO(255, 255, 255, .22),
    );
  }

  @override
  bool shouldRepaint(covariant _CdFacePainter oldDelegate) => false;
}
