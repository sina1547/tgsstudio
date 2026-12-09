# UI Inventory — source inspection

**Source:** `main@70e391c5d11d5bb410b8f056f8b8c1f25be0f627`

| UI area | Confirmed source components / controls |
|---|---|
| Editor workspace | `EditorScreen`, `CanvasArea`, `EditorCanvas`; responsive dock height is 48% of maxHeight clamped to 300–440dp |
| Dock panels | Timeline, Effects, Tools, Properties, Layers; inline composition and responsive geometry |
| Layers | `LayersPanel`; 48dp rows; select all/deselect; hierarchy; type icon/name; visibility; lock; expand/collapse; overflow actions |
| Timeline | `TimelinePanel`, `LayerTracks`, `TimelineCanvas`, `KeyframeBar`; 34dp header, 28dp ruler, 42dp clip rows, 168dp max viewport |
| Effects | `EffectsPanel`; applied effects, categories, recents/favorites, support/live-preview flags, per-effect editor |
| Tools | `ToolsPanel`, `ToolSettingsWindow`; dynamic groups, selected state and settings |
| Add | `AddPanel`, `AddTile`; Rectangle, Ellipse, Star, Polygon, Pen path, Text, SVG, Null, Linked Null, Empty Group |
| Properties | `ToolWindowProperties`; tabs Transform, Appearance, Shape, Path, Blend; separate Touchpad toggle |
| Transform | X/Y, width/height, linked scale, Sx/Sy, Rotation, Ax/Ay, alignment/distribution; layer timing conditional on LayerTarget |
| Appearance | Opacity, Fill, Stroke, Gradient; cap, join, stroke alignment, miter, dash/gap/offset; gradient stops |
| Shape / Path | Shape-specific controls, Trim Paths, path node edit/open/close/smooth/corner/delete/convert, Mask and Track Matte |
| Blend | `BlendModeSection`; LayerTarget only |
| Touchpad | `PathTouchpad`, `PathTouchpadWindow`; square pad, Move toggle, node handle mode, sensitivity 0.15–2.5 |
| Dialogs | `TextDialog`, `LiveTextDialog`, `ExportDialog`, animation export settings, canvas workspace/size, settings, about |
| Color | `ColorPickerDialog`; HSV/RGBA, optional eyedropper and callbacks |
| Shared controls | `IconBtn`, `SmallButton`, `SectionHeader`, `NumberField`, `StepperField`, `GestureSlider`, `Swatch`, `Dot`, `Labeled` |
| Icons | `Icons.kt` enum `Ic`; Canvas drawing on 24-unit grid, 2-unit stroke, round caps/joins |

Additional sources requiring review: `ColorPicker.kt`, `EditorState.kt`, `SceneDrawer.kt`, `FrameContent.kt`, `GraphEditor.kt`, `Gallery.kt`, `App.kt`.
