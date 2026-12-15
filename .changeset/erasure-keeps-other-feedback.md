---
"hephaestus": patch
---

Erasing a person, or a person's deletion of their own account, now also keeps other developers' feedback that never read the erased person's words. Feedback that the mentor writes, and feedback on the work, now records whose words its composition read, and the erasure reads that record. Erasing one person can still delete another developer's feedback when that feedback has no complete record and its review read the person's words. That is the case for private feedback that the mentor did not write, for feedback composed from earlier feedback without a record, and for feedback from before this release. Such feedback records the people whose words it can contain, for as long as it is stored. Feedback from before this release also goes when any of its copy receipts was gone at the upgrade and an earlier result of the same workspace copied the erased person's words.

**Operators:** stop every server and agent role before you start this release. The release adds a person-data store, and a server of the previous release fails an erasure request that names it.
