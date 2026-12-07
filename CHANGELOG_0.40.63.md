# TGS Studio 0.40.63

- Fix Alight Motion XML color import: the XML parser normalizes tag names to lowercase, so matching the mixed-case `fillColor` tag silently failed and defaulted every fill to white.
- Match the normalized `fillcolor` tag for shape fills, text colors, solid colors, and stroke color lookup.
- Add RGB regression tests for red, green, and blue imported fills, and strengthen the existing nested-scene color assertions.
