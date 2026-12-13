# Telegram TGS export pipeline

The TGS export path operates on a deep copy of the editable document.

- Private `_am*` XML round-trip snapshots are removed from the exported Lottie payload only; they remain available in the open project.
- When every animated contour coordinate uses the same keyframe timeline and cubic easing, the importer keeps those easing handles on the Lottie path keyframes instead of expanding each interval into eight samples.
- If vertex/tangent tracks use different timing curves, the importer retains its conservative sampling path. Redundant linear path samples are then reduced only when every vertex and tangent stays within 0.25 px of the retained interpolation.
- JSON is serialized directly into the gzip stream. Validation reuses the byte count of the exact encoded payload instead of compressing it again.
- The final compressed TGS payload is checked against Telegram's 64 KiB limit before it is returned to the host app.

These optimizations do not modify the source project, layer transforms, pivots, or parent hierarchy.
