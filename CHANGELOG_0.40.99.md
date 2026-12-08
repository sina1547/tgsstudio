# TGS Studio 0.40.99

## Image import and rendering
- Bound SAF/XML/TGS import stream reads and added regression coverage for exact-limit, oversized, and zero-length-read streams.
- Preload the active scene's embedded and external raster assets on an IO dispatcher, reuse the bounded image cache, and surface missing, invalid, oversized, or permission-revoked external image diagnostics.
- Apply the same 32 MB source-file limit to local external images in both native and Lottie fallback renderers.
- Serialize cache misses so simultaneous frame requests do not decode the same image more than once.

## Text-to-Shape
- Replace bitmap-derived filled text contours with native Android font glyph paths via Paint.getTextPath, then convert closed contours to editable cubic Bezier paths.
- Preserve separate contours and counters, multi-line layout, first-strong RTL shaping, alignment, tracking, line height, italic styling, and custom TTF/OTF font selection.
- Add numeric font-weight support (100–900) on Android P and newer, with normal/bold fallback on older supported Android versions.
- Persist font weight, tracking, and alignment with editable text groups; failed outline extraction leaves the source text unchanged.
- Keep the original centerline mode available as a separate raster-skeleton workflow.

## Verification
- Add API 34 Android instrumentation coverage for Persian and mixed-direction text outlines, glyph counters, invalid font handling, embedded PNG alpha, and inaccessible content URIs.
- Retain all existing importer, renderer, editor-session, export, and regression tests.
