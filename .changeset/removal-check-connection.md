---
"hephaestus": patch
---

A send of feedback uses one database connection fewer while it checks for a running erasure. Many sends at the same time then wait less for a free connection.
