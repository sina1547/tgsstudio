# TGS Studio 0.40.23

## Effects and stability
- Complete partial final cycles for looping effects so they remain animated through the work-area end.
- Calculate transform-effect pivots and parenting at the effect start frame to avoid mismatched animated-parent transforms.
- Do not report a transform effect as applied when its controller could not be created.
- Remove the full generated Fake 3D / Raster Extrude subtree atomically while retaining the original artwork.
- Apply entrance opacity to the shared 3D controller instead of overwriting the source layer's opacity animation.

## Raster Extrude UI and tests
- Show concise, mode-relevant controls for the six Raster Extrude modes.
- Add behavior-level assertions for the mode trajectories and partial loop completion.
- Preserve the existing Fake 3D controls and all existing project content.
