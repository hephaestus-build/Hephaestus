---
"hephaestus": patch
---

The key script of the k3s installer stops when `openssl` fails while it prints a key. Before, it could store the part that was already printed as the key.
