# TGS Studio 0.40.98

## Fixes
- Fixed the SceneBuilder image-path handoff and the importer/editor test API mismatches that caused the failed CI builds.
- Resolved text-conversion callback scope and numeric type mismatches without removing existing tests or editor behavior.
- Added bounded reads for SAF image, SVG, and composition imports, plus bounded embedded/external image decoding to reduce peak memory use.

## Image assets
- Preserved external image paths through SceneBuilder and SceneLayer.
- Added ContentResolver-backed loading for `content://` assets in the native canvas, Lottie fallback renderer, animation export, and project thumbnails.
- Attempted persistable URI grants when the provider supports them.
- Embedded accessible external raster assets into portable Lottie JSON exports.
- Kept Telegram TGS validation strict: raster image layers are rejected because they are prohibited by the TGS validator.

## Text to Shape
- Applied the currently imported TTF/OTF font file when available, retaining the existing system-font fallback.
- Preserved live-text fill and stroke styling in the renderer and vector conversion.
- Kept multiple closed contours so counters in glyphs remain separate vector paths.
- Preserved the original live-text layer when outline conversion fails; retained Undo support.

## Regression coverage
- Added coverage for PNG/JPEG and external/content URI image-layer preservation.
- Added image transform, pivot, scale, rotation, and opacity assertions.
- Added text-conversion failure preservation, multiple-contour/counter, and stroke-preservation tests.
- Added export coverage proving Lottie JSON retains raster assets while Telegram TGS export rejects them.
