# TGS Studio — Source-faithful UI SVG extraction

This package reconstructs the **actual Android editor UI in the repository source**, rather than generic text boxes. It is based on the `main` branch at commit `70e391c5d11d5bb410b8f056f8b8c1f25be0f627` (TGS Studio 0.42.6, versionCode 177).

## Source components used

| SVG | Actual source |
|---|---|
| 00 Editor overview | `ui/EditorScreen.kt` (workspace: top bar, canvas, playback strip, dock tabs) |
| 01 Top bar | `ui/EditorScreen.kt` (TopBar call site) |
| 02 Playback | `ui/EditorScreen.kt` (PlaybackBar call site) |
| 03 Timeline | `ui/TimelinePanel.kt` (LayerTracks, ruler, layer lanes, property/keyframe tracks) |
| 04 Layers | `ui/LayersPanel.kt` (selection toolbar, nested rows, visibility and lock controls) |
| 05 Effects | `ui/EffectsPanel.kt` (browse/recent/favorites, category/effect selection) |
| 06 Tools | `ui/AddPanel.kt` and `ui/EditorScreen.kt` (tools panel) |
| 07 Properties | `ui/PropertiesPanel.kt` (Transform, Appearance, Shape, Path, Blend, Touchpad) |
| 08 Touchpad | `ui/PathTouchpad.kt` (floating panel header, Move mode, path pad) |
| 09 Dialogs | `ui/Dialogs.kt` (TextDialog and form controls) |
| 10 Color & Blend | `ui/PropertiesPanel.kt` (appearance and blend controls) |
| 11 Keyframes | `ui/TimelinePanel.kt` (keyframe lanes and controls) |

## Theme fidelity

The primary dark palette uses the exact values from `ui/Theme.kt`:
- Background `#101010`; Panel `#1A1A1A`; PanelRaised `#242424`; PanelHigh `#303030`
- Accent `#00C878`; AccentSoft `#123A2B`; Violet `#9A78F2`; Green `#43C59A`
- TextPrimary `#F2F2F2`; TextMuted `#A0A0A0`; Divider `#353535`

## Important fidelity note

These are editable vector reconstructions of the real source-defined components, not runtime screenshots. The editor is data-driven: selected layers, project contents, theme, language, canvas size and scroll position change the rendered state. Each SVG therefore documents a representative source-backed state and preserves the component hierarchy and control styling; it cannot encode every live state from a particular project file. Dimensions are normalized for convenient editing and are not Android dp screenshots.

## Files

All SVGs are standalone, editable XML vector documents. Open them in Inkscape, Figma, Illustrator, or a text editor. No application source files are modified by this package.
