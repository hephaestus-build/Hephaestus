---
"hephaestus": patch
---

Hephaestus sends each comment, reply and thread change to GitHub or GitLab at most once.
After a server error or a lost connection, it first looks for the text at the provider before it writes again.
It does not write an answer to a review command again after such an error.
After a restore, an answer to a review command that an earlier account of the connection posted ends as unconfirmed. It does not hold up what Hephaestus sends next.
