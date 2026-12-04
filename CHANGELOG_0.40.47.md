# TGS Studio 0.40.47

- Bound undo/redo snapshot retention by estimated memory cost so large imported TGS documents do not retain dozens of full-document copies.
- Skip creating a full-document undo snapshot when the document exceeds the safe snapshot budget; keep document edits observable through the history revision.
- Limit SVG text input to 8 MB before XML parsing to avoid unbounded import allocations.
- Increase Android versionCode to 115.

## Validation
- GitHub Actions build and signed APK verification are required before release delivery.
