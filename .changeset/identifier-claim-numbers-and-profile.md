---
"hephaestus": patch
---

An OpenID Connect **Identifier claim** can now be a whole number, such as a personnel number.
Hephaestus now refuses profile claims that people can often edit, such as `name` or `nickname`, as the identifier claim.
