# TGS Studio 0.40.74

- Corrected Alight Motion `embedScene` anchor handling so source pivot compensation is not applied twice.
- Assigned globally unique asset IDs to nested precompositions whose source layer IDs repeat across scenes.
- Counted effects once at their owning layer instead of recounting nested scene effects.
- Expanded the real Esfand calendar regression checks for all nested groups, shapes, text layers, paths, effects, and animated circle placement.

- The calendar hierarchy regression is evaluated at frame 45 so the weekday card, all three date cards, and animated circular badges are simultaneously active.
