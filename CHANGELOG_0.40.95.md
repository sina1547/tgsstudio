# TGS Studio 0.40.95

- Decode embedded and external image assets with bounds-first sampling, limiting the largest bitmap dimension to 2048 px.
- Replace entry-count image caches with byte-weighted 24 MB LRU caches to reduce large-project memory spikes.
