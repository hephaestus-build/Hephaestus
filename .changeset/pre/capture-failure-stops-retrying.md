---
"hephaestus": patch
---

A review no longer retries work that it can never read. Work with a file over the size limit, or with a kind of file that Hephaestus cannot read, now stops at once with its own reason instead of a temporary failure. A record that Hephaestus stored and cannot read now stops the review, answers 500, and raises the alert `HephaestusStoredRecordInvalid`, with its record id in the server log.
