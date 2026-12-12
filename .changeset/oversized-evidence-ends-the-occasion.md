---
"hephaestus": patch
---

**Practice review:** An event on work whose evidence is too large for a review now ends at once as withheld, with the reason `EVIDENCE_TOO_LARGE`. Before, the server tried again until the event expired. A newer version of the work opens a new event. **API:** item events, the item trace and review request responses can carry the new reason `EVIDENCE_TOO_LARGE`.
