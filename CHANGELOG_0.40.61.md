# TGS Studio 0.40.61

## Alight Motion XML visibility fix

- Correctly convert implicit Alight Motion transform defaults into Lottie percentages.
- Shapes without an explicit `<scale>` now retain 100% scale instead of becoming 1% size.
- Layers without an explicit `<opacity>` now retain 100% opacity instead of becoming 1% visible.
- Added a renderer-level regression test using a native Alight Motion rectangle with no scale or opacity nodes.

Version code: 129
