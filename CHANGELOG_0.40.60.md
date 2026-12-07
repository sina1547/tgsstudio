# TGS Studio 0.40.60

- Import native Alight Motion path contours represented by contour/knot/p data, including animated vertex and handle keyframes.
- Read actual stroke thickness from the nested size property rather than the end-size animation metadata.
- Keep Alight Motion XML previews on the native scene renderer so unsupported fallback rendering cannot cover the canvas with an opaque black frame.
- Add regression tests for knot-based geometry, animated path positions, and stroke thickness.
