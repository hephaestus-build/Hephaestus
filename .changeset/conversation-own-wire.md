---
"hephaestus": patch
---

The conversation API now answers an ask with 202 Accepted, reads one turn by its ID, and returns on each question the page it was asked from, so "Try again" can send it again. The routes of a person's own conversation are a preview: they answer 501 until a later release implements them.
