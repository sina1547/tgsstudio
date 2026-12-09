# TGS Studio UI extraction package

**Repository source:** `sina1547/tgsstudio`  
**Source branch:** `main`  
**Source commit:** `70e391c5d11d5bb410b8f056f8b8c1f25be0f627`  
**Package branch:** `ui-extraction-package`

## What this package is

The SVG files are editable, source-derived schematics of the actual Jetpack Compose UI components. Their control names, order, interaction roles, and any explicit dimensions are taken from the source files listed below. Dynamic data (layer names, effect catalogue entries, selected values) is represented with neutral placeholders rather than invented project content.

**Important accuracy boundary:** a static SVG cannot reproduce Compose runtime measurement, device density, responsive constraints, scrolling position, current selection, open menus, animation, or every theme/state combination. Therefore these files are not claimed to be pixel-perfect screenshots. Exact dp values are included only where the source explicitly sets them. Other frame dimensions are schematic working canvases for redesign.

## Source mapping

| SVG | Compose source / composable |
|---|---|
| 00 Editor Overview | `EditorScreen.kt`, `EditorCanvas.kt`, `PanelTabBar`, `PlaybackBar` |
| 01 Panel tabs | `EditorScreen.kt` → `PanelTabBar` |
| 02 Playback | `EditorScreen.kt` → `PlaybackBar` |
| 03 Timeline | `TimelinePanel.kt` → `TimelinePanel`, `LayerTracks`, `TimelineCanvas`, `KeyframeBar` |
| 04 Layers | `LayersPanel.kt` → `LayersPanel`; row height 48dp |
| 05 Effects | `EffectsPanel.kt` → `EffectsPanel` |
| 06 Tools | `EditorScreen.kt` → `ToolsPanel`, `ToolGroupHeader`, `ToolDrawerItem`, `ToolDrawerAction` |
| 07 Properties | `PropertiesPanel.kt` → `ToolWindowProperties` and section composables |
| 08 Touchpad | `PathTouchpad.kt` |
| 09 Dialogs | `Dialogs.kt`, `AddPanel.kt` |
| 10 Color and Blend | `Theme.kt` → `StudioColors`; `PropertiesPanel.kt` → `BlendModeSection` |
| 11 Keyframes | `TimelinePanel.kt` → `KeyframeBar` |

## Theme tokens

Dark theme values are copied from `Theme.kt`:
- Background `#101010`
- Panel `#1A1A1A`
- PanelRaised `#242424`
- PanelHigh `#303030`
- Accent `#00C878`
- AccentSoft `#123A2B`
- TextPrimary `#F2F2F2`
- TextMuted `#A0A0A0`
- Divider `#353535`

Light and Neon themes are also defined in `Theme.kt`; the SVGs use the Dark theme unless explicitly labeled otherwise.

## Validation

- Each SVG must parse as XML and contain one root `svg` element.
- The source commit and component mapping above are the extraction reference.
- A visual screenshot comparison is not claimed because no runtime screenshot was used.
