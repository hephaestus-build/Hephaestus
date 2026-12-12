---
"hephaestus": patch
---

A data export no longer shows as failed when a retried generation completed it. The failed attempt now leaves the result to the retry that is still building the export. The export generation failure metric does not count that attempt, because the retry reports the result.
