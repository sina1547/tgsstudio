# TGS Studio 0.38.0

## Editable TGS import and path replacement

- Import SVG and TGS/Lottie JSON through the Add Media action.
- Import TGS as a native precomposition layer instead of flattening it to a rendered image.
- Preserve imported composition layers, nested precompositions, image assets, and animation data in the document tree. Imported asset identifiers are namespaced to avoid collisions with the host project.
- Expose nested composition layers and their shape groups/paths in the Layers panel.
- Replace a selected destination path with the geometry and keyframes of another selected path, including paths inside imported SVG/TGS content. Destination group transforms and paint styling remain in place.
- Bump Android versionName to 0.38.0 and versionCode to 51.

## Notes

- Unsupported Lottie features remain in the imported JSON tree when they are not edited by the current renderer/editor.
- SVG import continues to convert supported vector primitives to editable native paths; unsupported SVG constructs are reported/skipped by the existing importer.
