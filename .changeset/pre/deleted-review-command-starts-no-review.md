---
"hephaestus": patch
---

A `/hephaestus review` comment on a GitHub pull request no longer starts a review when GitHub delivers the new comment after its deletion, or after an edit that removed the command. If GitHub delivers the same comment twice, the second delivery no longer gets the answer that Hephaestus did not start a review, once the review of the first is saved. On GitHub, Hephaestus now ignores a review command from a person whose data was erased, as it already does on GitLab.
