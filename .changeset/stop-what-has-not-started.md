---
"hephaestus": patch
---

**Operators:** Stop every role for the upgrade. The migration lets the table `agent_action` hold a new value, for a message that Hephaestus stops before it is sent. A server of the previous release cannot read that value. The migration changes no row.
