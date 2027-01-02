---
"hephaestus": patch
---

Before Hephaestus requests credentials for a checkout, it checks that the connected Git server is still the one for which it permitted the repository. If the server changed, the checkout stops.
