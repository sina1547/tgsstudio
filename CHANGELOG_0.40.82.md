# TGS Studio v0.40.82

- Add a native Scene-to-VectorSceneGraph adapter that projects the evaluated Android renderer scene without flattening or replacing the editable Lottie/XML document.
- Preserve exact renderer affine matrices, source XML snapshots, source attributes, nested precompositions, live text payloads, transform keyframe values/easing metadata, blend-mode names, mask geometry and matte relationships in the vector graph.
- Extend SVG geometry projection with path-local matrices, linear/radial gradients, stroke style metadata, node blend/mask/matte diagnostics and correct nested opacity composition.
- Add adapter tests for source retention, transform tracks, exact matrices and nested opacity.
