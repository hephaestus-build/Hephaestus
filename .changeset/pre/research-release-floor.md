---
"hephaestus": patch
---

A research dataset export now needs at least 20 participants. With fewer, Hephaestus refuses the export and records nothing. The minimum is `config.researchMinPeople` in the chart (`HEPHAESTUS_RESEARCH_MIN_PEOPLE`). You can raise it, but the chart and the server refuse a value below 20.
