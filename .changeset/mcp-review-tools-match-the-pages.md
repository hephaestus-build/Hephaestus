---
"hephaestus": minor
---

The review tools for a workspace admin's MCP client return more fields of the review pages. `list_reviews` and `get_review` add the title and link of the work, outcome and feedback counts, and the model. `get_review_queue` adds the title and link of the work. `get_review` also names the person who requested the review, and gives the cost. `get_review_call` can return the request and answer, which can quote code and results. For a call of a practice test, the client needs `practices:write`. `list_members` adds the names of the members and the fields of the **Members** page. `list_practice_cases` adds the version, the limitations and the note. Each of these tools tells the client to treat text from the work and from people as data.
