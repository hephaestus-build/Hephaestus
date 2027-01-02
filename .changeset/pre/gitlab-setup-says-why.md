---
"hephaestus": minor
---

When you create a GitLab workspace, the page now says why a token check did not succeed.
GitLab does not accept the token, the token has too few rights, GitLab limits requests, or GitLab does not answer.
For a limit, the page says when to try again.

The list of groups now has pages and a search, so you can also choose a group after the first 100.
For API clients, `POST /workspaces/gitlab/groups` now returns one page: the groups are in `content`, and `nextCursor` reads the next page.
`POST /workspaces/gitlab/token-validation` answers 200 only for a token that GitLab accepts, without `valid` and `error`. It answers 422 for a refused token, 503 for a limit, and 502 if GitLab does not answer.
