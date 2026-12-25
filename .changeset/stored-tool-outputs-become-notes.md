---
"hephaestus": minor
---

The upgrade removes the stored output of commands and the stored text of files that Hephaestus read during conversations in earlier releases. A note of what Hephaestus read or ran, and when, stays. The upgrade also removes the text of the summaries that Hephaestus wrote of long conversations, because a summary can quote such an output. All messages and answers stay. In a long conversation, Hephaestus can know less about the older part until it reads the sources again.

**Operators:** The removal is permanent. Only a backup from before the upgrade can bring the outputs and the summaries back. The upgrade takes longer: in a measurement, the conversion of 100,000 outputs of about 8 KB each took between five and six minutes. If your database holds more than 100,000, use the database maintenance procedure, as the migration note says.
