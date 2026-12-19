---
"hephaestus": patch
---

A person whose account came from a member sync can now get email from Hephaestus, such as security notices, role changes and product feedback updates. When they sign in with GitHub or OpenID Connect, Hephaestus saves the address that the provider verified, unless another account has it. An account that already signed in without an address gets it at its next such sign-in. An address that an account has without verification becomes verified when the provider verifies that same address. No other address replaces it. Sign-in with GitLab adds no verified address.
