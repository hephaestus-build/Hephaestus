---
"hephaestus": patch
---

If the API connects an Outline team that is already connected at the same address, Hephaestus now replaces only the key. Before, it also forgot its webhook in Outline, and that webhook stayed there.
