---
"hephaestus": minor
---

The review tools for a workspace admin's MCP client return more fields of the review pages. `list_reviews` and `get_review` add the title and link of the work, outcome and feedback counts, and the model. `get_review_queue` adds the title and link of the work. `get_review` also names the person who requested the review, and gives the cost. `get_review_step` returns what the step gave back, which can quote code and results. For a step of a practice test, the client needs `practices:write`. `list_members` adds the names of the members and the fields of the **Members** page. `list_practice_cases` adds the version, the limitations and the note. Each of these tools tells the client to treat text from the work and from people as data.

**Operators:** This update ends the access of each MCP client that can read practices, because its admin approved a narrower access. Workspace admins connect such a client again, once. The consent page says what it can read. If an admin approved a client during the upgrade, disconnect it and connect it again.

Some field names changed: a practice in `get_review` has `practiceSlug` and `reason` in place of `slug` and `reasonCode`, and a member in `list_members` has `account.id` in place of `accountId`. A page of `list_reviews` has 10 reviews in place of 25, a page of `list_review_steps` has 8 steps in place of 12, and a page of `list_members` has 15 members in place of 50.
