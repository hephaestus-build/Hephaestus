---
"hephaestus": minor
---

Work items, people and repositories in the API now include a reference to their tool and source.
Clients use the reference for names, links and numbers such as `#18` on GitHub and `!18` on GitLab.
Update the Chrome extension to 1.0.0-rc.32 or later. The API no longer returns `item.label`.
An unavailable reference contains only its availability.
The MCP tool `list_reviews` returns up to eight reviews per page so the references fit in the response.
