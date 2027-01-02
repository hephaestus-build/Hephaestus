---
"hephaestus": patch
---

When a person signs in for the first time and takes over the record that a sync had made for them, the feedback that was queued or started for that record is kept. A waiting comment is still sent. A comment that may already be on the pull or merge request is checked first, also after a database restore and when a second record of the same person joins later, so it does not appear a second time. Before, the server deleted these actions with the old record.
