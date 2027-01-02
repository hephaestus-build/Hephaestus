---
"hephaestus": patch
---

If someone deletes an Outline document or collection while the workspace is suspended, Hephaestus now erases the text and authors that its copy had. Before, it did not take the event. The text of a document could stay until a full sync after the resume, and the text of a deleted collection could stay for longer. For a document, the event must contain the time of the last change (`payload.model.updatedAt`). Without it, Hephaestus must ask Outline, so a suspended workspace still does not take the event.

A deletion now also empties the waiting webhook events that name the document or the collection, but not another deletion. This does not apply to events that arrived before this version. They stay until Hephaestus handles them or their retention period ends.

Of the deletion itself, Hephaestus stores only the IDs and the times. Outline sends the whole document with it.
