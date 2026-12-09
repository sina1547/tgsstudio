# Missing / Unverified Elements

This file records known gaps between the current 13 SVG drafts and the Kotlin source on `main@70e391c5d11d5bb410b8f056f8b8c1f25be0f627`.

## Confirmed gaps

1. **Overview:** current drawing contains a sample canvas composition and sample layer names that are not established as the current runtime project.
2. **Top bar:** no standalone `TopBar` Composable was found in the inspected `EditorScreen.kt`; the screen uses inline composition.
3. **Playback:** no standalone `PlaybackBar` Composable was found in the inspected `EditorScreen.kt`; playback logic is inline and state-driven.
4. **Timeline:** actual document layer rows, clip spans, animated property rows, keyframe positions and playhead position are runtime data.
5. **Layers:** layer names, hierarchy, type icons, visibility, locks, selection and context menu contents depend on the open project and user actions.
6. **Effects:** effect category catalogue, support state, favorites, recents, applied stack and each effect's parameters need source-driven extraction.
7. **Tools:** tool group contents, selected tool, expansion state and ToolSettingsWindow controls need full mapping.
8. **Properties:** the actual tab row is Transform / Appearance / Shape / Path / Blend, plus a separate Touchpad toggle. Touchpad is not a normal activeSection. Inspector is absent when no target is selected.
9. **Dialogs:** current Dialogs SVG does not cover the full set in Dialogs.kt and AddPanel.kt.
10. **Color and Blend:** ColorPickerDialog and BlendModeSection need separate extraction, including their conditional controls.
11. **Icons:** Icons.kt draws custom Canvas paths on a 24-unit grid. Unicode symbols and emoji in an SVG are not equivalent to these icons.
12. **Theme:** Light, Neon and Custom theme variants are not represented by the Dark-only drafts.
13. **Typography:** device font metrics, font scaling, Persian RTL shaping and Android rendering are runtime-dependent.
14. **Layout:** device density, system insets, parent constraints, text measurement, scrolling and window position are runtime-dependent.
15. **Additional UI sources:** ColorPicker.kt, EditorState.kt, SceneDrawer.kt, FrameContent.kt, GraphEditor.kt, Gallery.kt and App.kt need review and mapping where relevant.
16. **Validation:** XML parser and real SVG renderer checks have not been run; see VALIDATION_REPORT.md.

## Exact source-backed dimensions already identified

- Layers row: 48dp.
- Timeline layer header: 34dp.
- Timeline ruler: 28dp.
- Timeline clip row: 42dp.
- Timeline layer-track viewport max height: 168dp.
- Touchpad square aspect ratio: 1:1.
- Touchpad floating window width: min(280dp, maxWidth - 16dp).
- Add panel padding: 14dp.
- AddTile height: 78dp; icon: 26dp.
- Tools panel padding: 5dp; tool list max height: 620dp.
- Main workspace panel height: 48% of maxHeight clamped to 300–440dp.

Do not fill any gap by guessing. Mark the relevant element **Runtime-dependent** until a source value or controlled runtime capture exists.
