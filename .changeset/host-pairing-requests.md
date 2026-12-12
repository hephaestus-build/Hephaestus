---
"hephaestus": patch
---

Nothing changes for anyone yet: this release only puts the internal groundwork for pairing an editor, such as a Figma plugin, in place. The editor opens its request in the browser, and a member approves it by picking the code that the editor shows, or refuses it, but no page offers this yet. Operators can tune two new limits: `HEPHAESTUS_RATE_LIMIT_HOST_PAIRING_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_HOST_PAIRING_PERIOD` limit an editor's pairing requests for each address, and `HEPHAESTUS_RATE_LIMIT_HOST_CODE_ENTRY_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_HOST_CODE_ENTRY_PERIOD` limit how often each account can read, approve or refuse a pairing request.
