# TGS Studio — Source Mapping

**Source:** `main@70e391c5d11d5bb410b8f056f8b8c1f25be0f627`  
**Mapping rule:** a source path is a direct Kotlin reference. Dimensions are called exact only when an explicit Compose dp value is present. Coordinates and final rendered sizes not explicitly fixed by source are **Runtime-dependent**.

## Editor workspace and chrome

| SVG | Source component / definition | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `00_Editor_Overview.svg` | `EditorScreen.kt: EditorScreen`; `CanvasArea`; `EditorCanvas.kt: EditorCanvas` | Workspace uses `BoxWithConstraints`; background uses `StudioColors.Background`; dock panel height is `(maxHeight * 0.48f).coerceIn(300.dp, 440.dp)`. | No standalone full-screen screenshot component was found. Top chrome, canvas controls, playback and dock are composed in the screen. Device size, system insets, density, project content, and selected panel are Runtime-dependent. Existing overview sample content is not verified. |
| `01_TopBar.svg` | `EditorScreen.kt: EditorScreen` (inline composition; no standalone `TopBar` Composable found in inspected file) | Must be mapped to the actual inline controls and callbacks before being called extracted. | Existing project-name, metadata, icon placement, and 48dp height claims are not verified by a standalone source declaration. |
| `02_PlaybackBar.svg` | `EditorScreen.kt: EditorScreen` (playback state loop and inline playback UI) | Playback loop uses document frame rate, in/out points, and `state.loop`; playhead advances via `state.seek`. | No standalone `PlaybackBar` Composable was found. Exact controls, dimensions, and position require a complete line-by-line screen extraction. |
| `12_Panel_Tabs.svg` | `EditorScreen.kt: EditorScreen`; `EditorState.updatePanel`; `PanelTab` references | Dock/panel selection is state-driven. | Exact tab widths, labels, icons and order must be mapped from the complete inline composition; do not infer from the SVG draft. |

## Timeline

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `03_Timeline.svg` | `TimelinePanel.kt: TimelinePanel`, `LayerTracks`, `TimelineCanvas`, `KeyframeBar` | `LayerTracks` header row is `34.dp`; ruler is `28.dp`; clip rows are `42.dp`; layer row indent is `12.dp * depth`; timeline track viewport uses `heightIn(max = 168.dp)`; property rows use `ROW_H`. Header actions include Layers/count, Multi, Delete, Copy props, Paste props. | Frame labels are calculated from in/out points and pixels-per-frame; layer names, nested rows, clips, property rows, keyframe diamonds, selection, and playhead are document/state dependent. A static SVG cannot establish actual timeline content. |
| `11_Keyframe_Controls.svg` | `TimelinePanel.kt: TimelinePanel`, `TimelineCanvas`, `KeyframeBar` | Copy/paste keyframe actions exist; multi-keyframe selection and group drag are supported; per-property key controls are rendered in property rows. | Keyframe values, easing handles, selected key, frame location, property labels and editor controls depend on selected target and animation data. |

## Layers

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `04_Layers.svg` | `LayersPanel.kt: LayersPanel`; `buildRows`; `allLayerTargets` | Row height is `48.dp`; indentation uses `8.dp + depth * 18.dp`; row includes expand/collapse where children exist, type icon, name, visibility, lock for LayerTarget, and overflow menu. Header includes Layers, Select all, Deselect, and actions. | Row count, type, names, hierarchy, visibility, locks, selected/multi-selected state, menus, and operation availability are Runtime-dependent. |

## Effects

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `05_Effects.svg` | `EffectsPanel.kt: EffectsPanel`; `effectCategories`; `kindLabel`; `EffectMotionPreview` | Panel outer padding is `10.dp`; vertical spacing is `6.dp`. It includes applied effects, browse effects, category browsing, recent/favorite selection, support/live-preview indicators, and edit/apply flow. | Category data, supported effects, selection, applied effects, previews and each effect's parameter controls are data/state dependent. Each effect editor must be extracted separately to claim full coverage. |

## Tools and Add panel

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `06_Tools.svg` | `EditorScreen.kt: ToolsPanel`; `ToolSettingsWindow`; `AddPanel.kt: AddPanel`; `AddTile` | Tools panel outer padding is `5.dp`; scroll list has `heightIn(max = 620.dp)`. Add panel padding is `14.dp`; AddTile height `78.dp`, icon size `26.dp`. AddPanel includes Rectangle, Ellipse, Star, Polygon, Pen path, Text, SVG, Null, Linked Null and Empty Group actions. | Tool groups, selected tool, expanded group, dock position, settings window size and tool-specific controls depend on state and constraints. The SVG drafts need a separate AddPanel and ToolSettingsWindow extraction. |

## Properties

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `07_Properties.svg` | `PropertiesPanel.kt: ToolWindowProperties` | Actual selectors: Transform, Appearance, Shape, Path, Blend. Touchpad is a separate toggle button that opens/closes `state.touchpadWindowOpen`; it is not an activeSection. Horizontal scrolling; tab row spacing `4.dp`; content vertical spacing `3.dp`. | Inspector returns without content when selection is empty. Active section defaults to Transform and is saveable. Layer timing and blend controls are conditional on LayerTarget. |
| `07_Properties.svg` | `TransformSection`, `LayerTimingSection`, `AlignmentControls` | Transform has X/Y, width/height, linked-scale lock, Sx/Sy, Rotation, Ax/Ay; AlignmentControls includes Selection/Canvas targets and align/distribute actions. | Values, bounds and availability depend on selected object(s). |
| `07_Properties.svg` | `AppearanceSection` | Opacity; Fill; Stroke; Gradient. Stroke options include width, cap, join, alignment, miter limit, dash/gap/offset and solid/dashed actions. Gradient exposes color/opacity stops and Linear/Radial. | Actual color values, stop count, active picker, shape capabilities and conditional controls depend on target. |
| `07_Properties.svg` | `ShapeSection`, `PathSection`, `MaskSection`, `TrackMatteSection`, `BlendModeSection`, `TrimSection` | Shape, Path, mask, track matte, blend and trim functionality are separate source sections. Path actions include Edit nodes, Open/Close, Smooth, Corner, Delete point, Convert to path. | The SVG must not show all sections simultaneously as if they were one static screen. Visibility depends on active tab, target type and document capabilities. |

## Touchpad

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `08_Touchpad.svg` | `PathTouchpad.kt: PathTouchpad`, `PathTouchpadWindow` | Pad is square (`aspectRatio(1f)`); panel has 14dp corner radius, 10dp horizontal and 7dp vertical padding, vertical spacing 3dp. Window width is `280.dp.coerceAtMost(maxWidth - 16.dp)`; window has 14dp radius and 1dp border. Sensitivity slider range is `0.15f..2.5f`. | Window position is measured and clamped to available screen bounds; cursor, node selection, current tool, movement mode, sensitivity and gesture state are Runtime-dependent. |

## Dialogs, widgets and colors

| SVG | Source component | Extracted facts | Runtime-dependent / gaps |
|---|---|---|---|
| `09_Dialogs.svg` | `AddPanel.kt: TextDialog`, `LiveTextDialog`; `Dialogs.kt` | TextDialog fields include text, font import/system font, size, line height, weight, tracking, color, Bold, Italic, alignment, Filled outline/Centerline, Add/Save and Cancel. Dialogs.kt also defines ExportDialog, AnimationExportSettingsDialog, CanvasWorkspaceDialog, CanvasSizeDialog, SettingsDialog and AboutDialog. | A single SVG cannot represent the complete dialog catalogue. Each dialog and conditional state needs its own SVG. The stray text fragment after the close icon path was removed in the package branch; XML parser and renderer validation are still pending. |
| `10_Color_And_Blend.svg` | `ColorPicker.kt: ColorPickerDialog`; `PropertiesPanel.kt: BlendModeSection` | ColorPickerDialog manages HSV and RGBA input, color publication, optional eyedropper and cancel/done callbacks. BlendModeSection is shown for LayerTarget in Blend tab. | Current selected color, color fields, palette interaction, blend mode selection and enabled states are runtime-dependent. Separate color picker and blend mode assets are still needed. |
| Shared icon set | `Icons.kt: Ic`, `Icon`, `drawIcon` | Icon set is drawn on a 24-unit coordinate grid with 2.0-unit stroke, round caps and round joins; the enum defines the actual icon identifiers and Canvas path instructions. | Existing SVG icon glyphs must be replaced with exact vector translations of the relevant `drawIcon` branches. No Unicode character is an acceptable icon substitute. |
| Shared controls | `Widgets.kt: IconBtn`, `SmallButton`, `SectionHeader`, `NumberField`, `StepperField`, `GestureSlider`, `Swatch`, `Dot`, `Labeled` | IconBtn default size 44dp/icon 22dp; SmallButton height 38dp; SectionHeader vertical padding 10dp; StepperField buttons 44dp; Swatch default size 36dp. | Actual width, text width, enabled state, colors and final layout depend on parent constraints and caller parameters. |
| Theme | `Theme.kt: StudioColors`, `StudioTheme` | Dark, Light, Neon and Custom palettes are explicitly defined. See README token table for Dark values. | The active palette depends on theme preference and custom accent. |

## Additional source files discovered

`ColorPicker.kt`, `EditorState.kt`, `SceneDrawer.kt`, `FrameContent.kt`, `GraphEditor.kt`, `Gallery.kt`, and `App.kt` contain relevant state, rendering or additional UI. They have not all been mapped to separate SVGs. This is an explicit coverage gap, not an assertion that those files are irrelevant.


## Verified extraction corrections — 2026-12-09

The following declarations are present in inspected source snapshot `main@70e391c5d11d5bb410b8f056f8b8c1f25be0f627`; earlier statements in this document saying these standalone composables were not found are superseded:

| SVG | Actual declaration | Source-backed layout facts | Runtime-dependent facts |
|---|---|---|---|
| `01_TopBar.svg` | `EditorScreen.kt:1213-1250`, private `TopBar` | Row height 48.dp; horizontal padding 6.dp; Back 42.dp / 22.dp icon; Undo, Redo, Save 40.dp; Export 40.dp; More 38.dp; project column weight(1); divider 1.dp × 28.dp. | Project name, canvas dimensions, FPS, dirty indicator, undo/redo/save enabled states, theme, menu open state. |
| `02_PlaybackBar.svg` | `EditorScreen.kt:1477-1543`, private `PlaybackBar` | Row height 42.dp; horizontal padding 5.dp; spacing 2.dp; Prev 36.dp, Play/Pause 38.dp, Next 36.dp, Loop 36.dp; frame input width 46.dp / height 30.dp; Check and Settings 30.dp. | Slider receives remaining width; frame text width, frame/out-point values, thumb position, playing/loop state and frame-rate menu state. |
| `12_Panel_Tabs.svg` | `EditorScreen.kt:1557-1596`, private `PanelTabBar` | Height 54.dp; padding 5.dp horizontal / 4.dp vertical; spacing 3.dp; five equal-weight items in order Timeline, Effects, Layers, Tools, Properties; icon 18.dp; labels 9.sp. | Active tab, available width, localized labels and selection-dependent Properties behavior. |

These three SVGs were regenerated from the declarations above. Their 390dp-wide artboards are reference layouts, not claims that the app has a fixed 390dp viewport. Text values and state are placeholders where the Compose source reads project or UI state. Icon geometry is translated from the corresponding `Ic` drawing definitions in `Icons.kt`.
