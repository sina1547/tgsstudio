# TGS Studio 0.40.25

## 3D materials and layer organization
- Add configurable 3D backdrop color and gradient, light color, shadow color, and per-effect blend mode.
- Add material-aware shadow and bevel copies and a grouped gradient backdrop for Fake 3D and Raster Extrude.
- Keep generated effect layers as parent/child rows in the timeline, with effect controller groups collapsed by default and expandable on demand.
- Add timeline multi-select mode and a dedicated Delete Selected action.
- Resolve layer deletion by stable Lottie layer IDs so deleting multiple selected rows cannot stop after an array index shifts.
- Display the selected layer or nested subgroup name beside its canvas selection bounds.

## Compatibility
- Existing effect presets continue to load with safe defaults for the new material properties.
- No existing effect types or project data are removed.
