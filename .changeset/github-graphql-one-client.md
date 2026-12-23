---
"hephaestus": patch
---

Hephaestus now sends feedback to GitHub until GitHub itself says to wait. Before, it held feedback back when few calls were left.
All workspaces with the same access to GitHub share one wait.

The connection page shows how many calls are left and until when GitHub makes Hephaestus wait, as GitHub said it last.
After a restart of the server, the page shows this from the first answer of GitHub on.
If somebody renews the token of a connection between two pages of issues or pull requests, the sync now goes on with the new token.
If the token changes while Hephaestus reads a page, the sync still stops, and the next sync uses the new token.
The metrics whose names begin with `github_graphql_ratelimit_` are gone. The connection page shows the calls that are left.
