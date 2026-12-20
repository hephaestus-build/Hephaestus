---
"hephaestus": patch
---

A maintainer's `/publish` now looks for an earlier public issue of the report before it creates one. If it finds one, it links that issue and creates no second one in the public repository. It still creates a new public issue for a report that its reporter made private and then allowed public again. If the private repository is unreachable, `/publish` tries again and then comments that the report cannot be published now. After a restore, Hephaestus can check product-feedback issues on GitHub before it files, moves, publishes or scrubs them again. No restore holds sends yet, so these checks do not run.
