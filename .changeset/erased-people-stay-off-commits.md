---
"hephaestus": patch
---

A person who was erased now also stays off commits that Hephaestus reads later if GitHub or GitLab no longer names an account for their email. For this, an erasure keeps a keyed hash of each email that only this person had on their profile or beside a linked commit. It never keeps the email itself. An erasure from an earlier version kept no such hash. The admin guide names the other limits.

One commit can be the only one that shows the email of both its author and its committer. A GitHub sync now looks up both of them. Earlier it could look up the same one each time, and the other got no link to their profile.
