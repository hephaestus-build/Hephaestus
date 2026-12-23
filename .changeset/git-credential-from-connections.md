---
"hephaestus": patch
---

The connection page now also shows a refused token when only Git met the refusal. Before, the connection stayed green and only the commits were missing.
When a sync cannot fetch a repository, the error at that repository now says why: GitHub or GitLab refused the credential, the connection has no access to the repository, or the connection can use the API but not Git. The last error names the permission to check.
When GitHub ends the token of an App installation early, or an admin replaces a token during a fetch, Hephaestus fetches once more with the new token.
On a server without a configured GitHub App, a practice review of a public GitHub repository now reads the repository without a sign-in.
