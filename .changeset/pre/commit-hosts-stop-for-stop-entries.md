---
"hephaestus": patch
---

A host that follows commits now stops its servers before a commit with a new **Stop every role** entry, then applies the commit. Before, the old server ran beside the new one and could write data that the new version could not read. Hephaestus is not available on such a host during that upgrade. The installed deployment tooling decides this, so a host does it from the first update after the one that brings this change. See [Settings for the chart](https://docs.hephaestus.build/admin/pull-based-deployment#settings-for-the-chart).
