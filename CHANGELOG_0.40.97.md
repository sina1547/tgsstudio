# TGS Studio 0.40.97

- Add a direct Convert text to shapes action for imported native Lottie/Alight Motion text layers.
- Shape conversion uses Android text shaping with imported family, size, weight, italic, alignment, tracking, wrap width and line height, then writes editable Bezier contours into the same layer.
- Preserve the original layer transform, timing, parenting, blend mode and matte; conversion is undoable.
