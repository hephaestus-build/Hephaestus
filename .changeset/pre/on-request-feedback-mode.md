---
"hephaestus": minor
---

A practice can now use the On request feedback mode. Hephaestus still reviews the practice, but its feedback never appears on the work, also after Request review. While a practice is On request, its feedback stays off the practice page, also feedback that the page showed before. It stays out of any message that Hephaestus starts, and the practice's standing ignores it. An admin sets the mode through the API or the MCP tools. The admin consoles show the mode in badges and counts. A later release lets an admin choose it there.

**Operators:** Stop every role for this upgrade. A server of the previous release cannot read the new mode, so it must not run beside this one.
