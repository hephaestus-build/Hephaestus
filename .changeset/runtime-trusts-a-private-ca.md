---
"hephaestus": patch
---

The runtime now trusts the CA in `config.privateCa`, so a model endpoint or a state bucket can use its certificate.
Do not enable versioning, soft delete or object lock on the state bucket, or it keeps erased text.
