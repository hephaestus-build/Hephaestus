---
"hephaestus": minor
---

The review tools for a workspace admin's MCP client return the same fields as the review pages. `list_reviews`, `get_review` and `get_review_queue` add the title and link of the work, outcome and feedback counts, and the model. `get_review` also names the person who requested the review, and gives the cost. `get_review_step` returns what the step gave back. `list_members` adds the names of the members and the fields of the **Members** page. `list_practice_cases` adds the version, the limitations and the note. Each of these tools tells the client to treat text from the work and from people as data.

Some field names changed: a practice in `get_review` has `practiceSlug` and `reason` in place of `slug` and `reasonCode`, and a member in `list_members` has `account.id` in place of `accountId`. A page of `list_reviews` has 10 reviews in place of 25, a page of `list_review_steps` has 8 steps in place of 12, and a page of `list_members` has 15 members in place of 50.
