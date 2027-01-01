import 'dart:ui' show ImageFilter;

import 'package:flutter/material.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';

import 'package:flick/l10n/l10n.dart';
import 'package:flick/core/constants/app_constants.dart';

import 'full_player_visuals.dart';
import 'full_player_library_action.dart';
import 'package:flick/models/song.dart';

/// Lightweight, artwork-responsive frost shared by Android and iOS.
///
/// Unlike the larger moving mini-player, small static header buttons do not
/// need a refractive shader. They use one shared, clipped Gaussian backdrop
/// blur, a nearly clear neutral fill and a hairline highlight instead of an
/// opaque black scrim. Artwork brightness determines foreground contrast.
class FullPlayerHeader extends StatelessWidget {
  const FullPlayerHeader({
    super.key,
    required this.deviceLabel,
    required this.outputIcon,
    required this.song,
    required this.onClose,
    required this.onOutput,
    required this.onMore,
    this.brightArtwork = false,
    this.albumTitle,
    this.onAlbumTap,
  });

  /// Names the current audio output; shown as the output button's tooltip and
  /// accessibility label.
  final String deviceLabel;
  final IconData outputIcon;
  final Song song;
  final VoidCallback onClose, onOutput, onMore;

  /// The album the song is playing from. Shown as the centered context label;
  /// without one the label reads "Now playing" above the song title.
  final String? albumTitle;

  /// Opens the album when the context label is tapped.
  final VoidCallback? onAlbumTap;

  /// True when a bright full-bleed cover is directly behind the controls.
  /// Dark gradient/background modes keep the white foreground.
  final bool brightArtwork;

  // Strong dark foreground contrasts with translucent frost on midtone covers.
  static const Color _darkInk = Color(0xFF0B1118);
  // Reuse the native blur filter across rebuilds and all four controls.
  static final ImageFilter _frostFilter = ImageFilter.blur(
    sigmaX: 3.5,
    sigmaY: 3.5,
  );

  Color _foreground(double brightness) =>
      Color.lerp(FullPlayerVisuals.primaryText, _darkInk, brightness)!;

  List<Shadow> _glyphShadow(double brightness) => [
    Shadow(
      color: Color.lerp(
        Colors.black.withValues(alpha: .28),
        Colors.white.withValues(alpha: .18),
        brightness,
      )!,
      blurRadius: 2,
    ),
  ];

  @override
  Widget build(BuildContext context) => TweenAnimationBuilder<double>(
    // One continuous value keeps the label, glyphs and their soft contrast
    // shadows together. Rapid skips retarget from the currently painted ink.
    tween: Tween<double>(end: brightArtwork ? 1 : 0),
    duration: MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : AppConstants.animationVerySlow,
    curve: Curves.easeInOutCubic,
    builder: (context, brightness, _) => _buildHeader(brightness),
  );

  /// Clean, purposeful header: minimize, what is playing from, then output
  /// and more. Visual-mode controls live in the appearance settings instead.
  Widget _buildHeader(double brightness) => SizedBox(
    height: 58,
    child: BackdropGroup(
      child: Row(
        children: [
          _action(
            LucideIcons.chevronDown,
            lokalText('Minimize player'),
            onClose,
            brightness,
          ),
          const SizedBox(width: 8),
          Expanded(child: Center(child: _contextLabel(brightness))),
          const SizedBox(width: 8),
          _action(outputIcon, deviceLabel, onOutput, brightness),
          const SizedBox(width: 6),
          FullPlayerLibraryAction(
            song: song,
            builder: (icon, label, onTap) =>
                _action(icon, label, onTap, brightness),
          ),
          const SizedBox(width: 6),
          _action(
            Icons.more_vert,
            lokalText('More options'),
            onMore,
            brightness,
          ),
        ],
      ),
    ),
  );

  Widget _contextLabel(double brightness) {
    final trimmed = albumTitle?.trim();
    final String? album = (trimmed == null || trimmed.isEmpty) ? null : trimmed;
    final hasAlbum = album != null;
    final foreground = _foreground(brightness);
    final label = MediaQuery.withClampedTextScaling(
      // A context hint, not a control: keep it inside the 58 dp header.
      maxScaleFactor: 1.3,
      child: ConstrainedBox(
      constraints: const BoxConstraints(minHeight: 44, maxWidth: 240),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Text(
            lokalText(hasAlbum ? 'PLAYING FROM ALBUM' : 'NOW PLAYING'),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontFamily: 'CalSans',
              fontSize: 10,
              fontWeight: FontWeight.w600,
              letterSpacing: 1.4,
              color: foreground.withValues(alpha: .62),
              shadows: _glyphShadow(brightness),
            ),
          ),
          Text(
            album ?? song.title,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontFamily: 'CalSans',
              fontSize: 13,
              fontWeight: FontWeight.w500,
              color: foreground,
              shadows: _glyphShadow(brightness),
            ),
          ),
        ],
      ),
      ),
    );
    if (album == null || onAlbumTap == null) return label;
    return Semantics(
      button: true,
      label: lokalText('Open album {arg0}', args: {'arg0': album}),
      onTap: onAlbumTap,
      excludeSemantics: true,
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(12),
          onTap: onAlbumTap,
          child: label,
        ),
      ),
    );
  }

  Widget _action(
    IconData icon,
    String label,
    VoidCallback? onTap,
    double brightness, {
    bool selected = false,
  }) => _surface(
    label: label,
    onTap: onTap,
    selected: selected,
    child: SizedBox.square(
      dimension: 44,
      child: Icon(
        icon,
        size: 20,
        color: _foreground(brightness),
        shadows: _glyphShadow(brightness),
      ),
    ),
  );

  Widget _surface({
    required String label,
    required VoidCallback? onTap,
    required Widget child,
    bool selected = false,
  }) => Semantics(
    label: label,
    button: true,
    enabled: onTap != null,
    selected: selected,
    onTap: onTap,
    child: ExcludeSemantics(
      child: Tooltip(
        message: label,
        child: ClipRRect(
          borderRadius: BorderRadius.circular(999),
          child: BackdropFilter.grouped(
            // The same inexpensive frost as the footer, without a lens,
            // custom fragment shader, or separate vibrancy pass. BackdropGroup
            // lets the three isolated buttons reuse a single backdrop read.
            filter: _frostFilter,
            child: DecoratedBox(
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(999),
                color: Colors.white.withValues(
                  alpha: brightArtwork
                      ? (selected ? .22 : .15)
                      : (selected ? .19 : .12),
                ),
                border: Border.all(
                  width: .75,
                  color: Colors.white.withValues(
                    alpha: brightArtwork ? .30 : .21,
                  ),
                ),
              ),
              child: Material(
                color: Colors.transparent,
                child: InkWell(
                  borderRadius: BorderRadius.circular(999),
                  onTap: onTap,
                  child: child,
                ),
              ),
            ),
          ),
        ),
      ),
    ),
  );
}
