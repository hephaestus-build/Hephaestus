---
"hephaestus": patch
---

An erased person's issue, pull request, milestone, comment and review text stays erased when GitHub or GitLab sends the item again. Before, a refresh could write that text back. An item that an erased person writes after the erasure keeps no text either, also when Hephaestus never stored that person: it then stores an empty record with their GitHub or GitLab user ID, to recognize their work. Hephaestus does not review an erased person's issue, pull request or review. Other people lose the feedback about their part in that work: if a colleague reviewed the person's pull request, the erasure deletes the feedback about that review, as before. If a result about that work has no record of the person, it stays stored, but Hephaestus no longer shows its text or counts it in a practice profile. A new GitHub milestone of an erased person keeps its text until the next milestone sync reads its creator. GitLab milestones keep their text, because Hephaestus does not know who created them.

The upgrade marks erased items and erases the text of items that still name an erased person. It cannot find text that an earlier release wrote back without an author: that text stays readable. An earlier release linked a GitLab merge request, note or diff note to the sender of its event. If that sender is erased, their edit of another person's text is erased too. Hephaestus then does not review that merge request again, and no longer shows the feedback about it.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release can write erased text back beside the new schema. See *Stop every role before item text stays erased* in the migration guide.
