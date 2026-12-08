# TGS Studio v0.40.80

- Add a source-preserving editable vector scene graph foundation for Alight Motion XML.
- Retain nested node identity, source XML, text payloads, typography hints, masks/matte references, warnings, transforms and keyframe interpolation metadata independently of SVG.
- Add a deterministic SVG geometry projection with nested groups, pivot-aware affine transforms, fill/stroke alpha, fill rules and XML escaping.
- Add focused renderer unit tests for graph retention, pivot transforms and SVG escaping.

This is the first incremental architecture step. It does not claim complete XML-to-graph importer wiring, live OpenType glyph outlining, native Exclude compositing or full matte rendering; those require subsequent implementation and fixture-backed verification.
