---
"hephaestus": patch
---

When a workspace has the mentor on, the mentor now decides the review of a pull or merge request whose author has no linked, consenting account. It reads only what the review hands to the work and the work's public history, never a person's goals, advice or conversations. It waits until the review has ended, and decides only a complete or partial review: a review that failed or was cancelled ends the mentor's request without a model call. A review that stopped after it recorded a finding, and that a retry then finished, is decided too. It writes a comment on the work through the usual delivery, only where **Post on the work** is on, or stays silent and records why. An author without a consenting account gets a comment on the work only when the mentor decides to write one. A partial review with no public finding is recorded as partial, never as a pass.
