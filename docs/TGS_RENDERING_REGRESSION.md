# TGS Canvas Rendering Regression — Root Cause and Fix

## User-visible symptoms

Some Telegram TGS files opened to a completely transparent/blank canvas even though the Lottie renderer reported that it had started. Other files could appear only after playback, or show intermittent blanking/flicker. This was a renderer-selection and scene-construction regression in TGS Studio, not evidence that the affected TGS files were corrupt.

## Root causes

### 1. Canvas renderer routing used an export-level predicate

Canvas preview routing had been broadened from a content-based decision:

`hasUnsupportedSceneContent || hasPrecomp`

to a predicate that also treated the document marker `tgs=1` as sufficient:

`requiresLottieRendererForImportedTgs || hasUnsupportedSceneContent`

Ordinary editable TGS Studio documents can also contain `tgs=1`. That marker alone does not mean the scene requires Airbnb Lottie. As a result, many ordinary vector scenes were sent to the Lottie preview path even though the native scene renderer was the compatible path for them.

The fix separates the canvas-preview decision from the broader renderer decision used by export fallback. Ordinary TGS documents remain on the native canvas renderer; imported precompositions and explicitly unsupported scene content can still use Lottie.

### 2. A fully transparent Lottie frame replaced a valid native preview

When the Lottie preview produced a fully transparent bitmap, the canvas treated it as a valid replacement. This could hide a scene that the native renderer could draw.

The fix rejects that transparent preview result for canvas display and falls back to drawing the native scene.

### 3. Nested group contours were not propagated through the scene builder

The scene builder did not consistently carry contours from nested groups to the parent paint operation, including the nested group's transform composition. Some vector shapes could therefore disappear even when the renderer path itself was selected correctly.

The fix propagates nested contours and composes child-group transforms before the parent paint operation. Regression tests cover both nested and deeply nested groups.

## Regression coverage

Tests added or updated cover:

- A raw `tgs=1` document retaining native canvas preview routing.
- Imported precompositions and unsupported scene content continuing to use the Lottie fallback.
- Canvas preview routing remaining separate from export fallback routing.
- Transparent Lottie output not replacing the native scene preview.
- Nested and deeply nested group contours reaching the outer paint operator.

The GitHub Actions run for the code fix was Build #812 on `main`, associated with commit `ec6c0c16567cbbea5e68dab07f18fb7e7cd51537`. The run completed successfully. This documents CI status; it is not a substitute for device-level testing.

## Files involved in the code fix

- `app/src/main/kotlin/ir/sina/tgsstudio/ui/FrameContent.kt`
- `app/src/main/kotlin/ir/sina/tgsstudio/ui/EditorCanvas.kt`
- `renderer/src/main/kotlin/ir/sina/tgsstudio/renderer/SceneBuilder.kt`
- `app/src/test/kotlin/ir/sina/tgsstudio/ui/FrameContentTest.kt`
- `renderer/src/test/kotlin/ir/sina/tgsstudio/renderer/SceneBuilderTest.kt`

## Fixed release

- Version: `0.40.13`
- versionCode: `81`
- Build: `812`
- Release: [TGS Studio v0.40.13](https://github.com/sina1547/tgsstudio/releases/tag/build-812)
