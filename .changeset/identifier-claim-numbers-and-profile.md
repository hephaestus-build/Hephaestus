---
"hephaestus": patch
---

An OpenID Connect **Identifier claim** can now hold a JSON integer, such as a personnel number, written without a decimal point or exponent.
Hephaestus now refuses profile claims that people can often edit, such as `name` or `nickname`, as the identifier claim. A provider that already uses one keeps it until an admin changes the claim.
