---
"hephaestus": patch
---

Erasure recovery moves each ID sequence that the privacy journal can name past every ID that the journal recorded, before it replays a fact. It then keeps the next 1,000 IDs of each sequence free for rows that were written after the last fact or after the backup. The `privacy.journal.recorded` event gives the highest ID of each sequence as `privacy.journal.id.marks`. Copy it into the manifest fact as `idMarks`. If the runtime role cannot move a sequence, the recovery stops with the reason `ID_SEQUENCES` and replays no fact.
