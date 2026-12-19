---
"hephaestus": patch
---

A person whose account came from a member sync now gets security emails. The first sign-in saves the address that the sign-in provider verified. An account that already signed in without an address gets it at its next sign-in. An address that an account has without verification becomes verified when the provider verifies that same address. No other address replaces it. Hephaestus does not treat an address from GitLab sign-in as verified, so GitLab sign-in adds none.
