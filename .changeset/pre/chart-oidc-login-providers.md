---
"hephaestus": patch
---

The Helm chart can add an OpenID Connect login provider at the server's first start, through `config.auth.oidcProviders`, with the client secret in the Secret as `OIDC_<ID>_CLIENT_SECRET`. No admin sign-in is needed to add it.
