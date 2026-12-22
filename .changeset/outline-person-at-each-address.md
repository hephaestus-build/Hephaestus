---
"hephaestus": patch
---

If an Outline workspace has more than one server address, for example after a move, Hephaestus now treats the same Outline user of that team as one person when it erases a person or applies No AI. Before, an erasure reached only the address that the account links, and a later sync could list the person again. An account that somebody signed in to at another address stays until its own erasure. For every provider, a delivery of a person's data no longer contains the counts of the preview, because they can include rows at another address. A restriction from an earlier release reaches another address when a workspace next connects Outline there. It does not erase what that address already holds: request an erasure for the identity at that address.
