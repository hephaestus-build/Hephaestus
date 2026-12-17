---
"hephaestus": patch
---

An OpenID Connect **Identifier claim** can now hold a JSON integer, such as a personnel number, in the signed 64-bit range and written without a decimal point or exponent. Send other numbers as text.
Hephaestus now refuses profile claims that people can often edit, such as `name` or `nickname`, as the identifier claim. A provider that already uses one keeps it until an admin changes the claim.
