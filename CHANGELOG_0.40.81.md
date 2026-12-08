# TGS Studio v0.40.81

- Fix TimelinePanel property-track placement for selected layers inside nested precompositions; nested transform tracks now remain visible even when the selected layer has no top-level clip row.
- Render static properties as subdued duration lanes without inventing keyframe diamonds; animated properties continue to show their actual keyframe positions.
- Add importer regression coverage for static and animated Position, Pivot, Scale, Rotation and Opacity tracks.
