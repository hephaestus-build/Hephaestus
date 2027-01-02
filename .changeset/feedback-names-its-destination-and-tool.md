---
"hephaestus": minor
---

The Feedback list of **Practice reviews** now names the tool for a comment in every connected tool, for example **On Outline**. Before, it named only GitHub and GitLab and showed **On the work** for the other tools. The **Where** filter that a delivered count opens is now **Destination** and **Tool**.

**API clients:** `GET /workspaces/{workspaceSlug}/practices/reviews/feedback` and `…/feedback/reasons` no longer accept the `location` filter. Use `destination`, and `tool` for the tool of the work, for example `GITHUB`. A review feedback response no longer has `location`: read `destination`, and the tool from `item.kind`. `GET …/feedback/locations` is now `GET …/feedback/destinations` and returns `destination`, `tool` and `count`.
