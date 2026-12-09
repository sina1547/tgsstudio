# TGS Studio — UI extraction package

**Repository:** `sina1547/tgsstudio`  
**Source branch:** `main`  
**Source commit inspected:** `70e391c5d11d5bb410b8f056f8b8c1f25be0f627`  
**Package branch:** `ui-extraction-package`  
**Package base commit:** `2ca839ccd4b3c0ad4b8343c7604f74ec7184d1d7`  
**Backup ref:** `backup/ui-extraction-package-2ca839c`

## Accuracy statement

This package currently contains 13 legacy SVG drafts. They are **not yet a complete extraction of the current Compose UI** and must not be treated as pixel-accurate or fully source-verified. Several SVGs contain illustrative/sample content, generic glyphs, or values that are not established by the current Kotlin source. The extraction work therefore remains **incomplete**.

The current source of truth is the Kotlin source on `main`; no source files on `main` were changed. Values below are called exact only when they are explicit in Compose. Measurements affected by constraints, density, text metrics, scrolling, selection, or runtime state are marked **Runtime-dependent**.

## Current SVG inventory

| File | Intended scope | Current extraction status |
|---|---|---|
| `00_Editor_Overview.svg` | Editor workspace overview | Draft; not a runtime screenshot |
| `01_TopBar.svg` | Editor top controls | Not verified as a standalone Composable |
| `02_PlaybackBar.svg` | Playback controls | Not verified as a standalone Composable |
| `03_Timeline.svg` | Timeline and keyframes | Partial; runtime tracks and data are dynamic |
| `04_Layers.svg` | Layers panel | Partial; row data and menus are dynamic |
| `05_Effects.svg` | Effects browser and applied effects | Partial; catalogue and parameter UI are dynamic |
| `06_Tools.svg` | Tools panel | Partial; tool catalogue and state require full source mapping |
| `07_Properties.svg` | Properties inspector | Partial; tabs/sections are represented, but not every control |
| `08_Touchpad.svg` | Path touchpad | Partial; gestures and window placement are runtime-dependent |
| `09_Dialogs.svg` | Dialogs | Incomplete; currently mixes one text-dialog draft with a larger dialog scope |
| `10_Color_And_Blend.svg` | Color picker and blend modes | Partial; color picker and blend controls need separate source coverage |
| `11_Keyframe_Controls.svg` | Keyframe controls | Partial; dynamic property and keyframe values |
| `12_Panel_Tabs.svg` | Editor dock panel selection | Partial; tab layout depends on actual screen constraints |

## Confirmed source dimensions and behavior

- Main editor workspace panel height: `(maxHeight * 0.48f).coerceIn(300.dp, 440.dp)` in `EditorScreen.kt`.
- Layers panel row height: `48.dp` in `LayersPanel.kt`.
- Timeline layer-track header row: `34.dp`; ruler: `28.dp`; layer rows: `42.dp`; property row height uses `ROW_H` in `TimelinePanel.kt`.
- Timeline layer-track viewport: `heightIn(max = 168.dp)`; timeline panel content width depends on document duration, frame scale, and density.
- Touchpad: square aspect ratio `1f`; floating window width `280.dp.coerceAtMost(maxWidth - 16.dp)`; floating position is measured and clamped at runtime.
- Add panel: outer padding `14.dp`; AddTile height `78.dp`; AddTile icon size `26.dp`.
- Tools panel: outer padding `5.dp`; inner tool list has a runtime max height of `620.dp`.
- Properties tabs are `Transform`, `Appearance`, `Shape`, `Path`, `Blend`, and a separate Touchpad toggle. The Touchpad is **not** a sixth activeSection.
- Timeline layer row labels, keyframe tracks, selected states, and property rows are populated from the current document and selection: **Runtime-dependent**.

## Theme tokens

Values below are the exact Dark palette from `Theme.kt`; Light, Neon, and custom palettes also exist.

| Token | Dark HEX |
|---|---|
| Background | `#101010` |
| Panel | `#1A1A1A` |
| PanelRaised | `#242424` |
| PanelHigh | `#303030` |
| Accent | `#00C878` |
| AccentSoft | `#123A2B` |
| Violet | `#9A78F2` |
| Green | `#43C59A` |
| TextPrimary | `#F2F2F2` |
| TextMuted | `#A0A0A0` |
| Divider | `#353535` |
| Danger | `#FF7185` |
| Warning | `#FFC46B` |
| CheckerA | `#303030` |
| CheckerB | `#242424` |

## Source files inspected

Primary UI sources: `EditorScreen.kt`, `EditorCanvas.kt`, `LayersPanel.kt`, `TimelinePanel.kt`, `EffectsPanel.kt`, `PropertiesPanel.kt`, `PathTouchpad.kt`, `Theme.kt`, `Icons.kt`, `AddPanel.kt`, `Widgets.kt`, `Dialogs.kt`, `Lang.kt`.

Additional relevant UI sources found in the repository: `ColorPicker.kt`, `EditorState.kt`, `SceneDrawer.kt`, `FrameContent.kt`, `GraphEditor.kt`, `Gallery.kt`, and `App.kt`. They require review where their UI is reachable from the editor.

## Validation status

See `VALIDATION_REPORT.md`. The current package has **not** passed the requested full XML-parser and SVG-renderer validation. No Pixel Perfect claim is made.
