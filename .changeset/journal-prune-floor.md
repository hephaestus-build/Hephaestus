---
"hephaestus": minor
---

The privacy journal now records the boundary below which it deleted old facts. The backup holds the effect of every fact recorded before that boundary. With backups on, the journal keeps each fact one day longer.

**Operators:** before the upgrade, set `privacyJournal.retention` to longer than 24 hours if you set it to 24 hours or less. The default is 35 days. The server does not start with a shorter retention.
