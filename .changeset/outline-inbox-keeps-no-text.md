---
"hephaestus": patch
---

Hephaestus no longer stores the complete Outline document that arrives with a change notice. Outline sends such a notice for each collection, also for collections that nobody selected in Hephaestus. Until now, Hephaestus stored each notice as it arrived, with the title, the text and the people of the document. A handled notice stayed for 3 days, and a failed notice for 30 days.

Hephaestus now stores only the event, the times, and the IDs of the notice, the document and its collection. For a document of a selected collection, it reads the title, the author and the text from Outline, as the regular sync does.

Notices that Hephaestus stored before this update go by themselves after the same 3 or 30 days. To remove the failed ones earlier, an operator can shorten `hephaestus.connections.inbox.failed-event-retention`. This setting applies to the failed events of all integrations, and a failed event can be replayed only while it is stored.

If somebody restores a deleted document before Outline sends the notice of the deletion, this notice no longer erases the stored text.
