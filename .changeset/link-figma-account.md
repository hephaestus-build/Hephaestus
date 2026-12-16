---
"hephaestus": minor
---

You can connect your Figma account in **User settings** and disconnect it there later.
To offer this option, set `config.figma.oauthClientId` in Helm, add `FIGMA_OAUTH_CLIENT_SECRET` to the release Secret, and copy the redirect URI from **Login providers** into the Figma app.
The optional `FIGMA_OAUTH_DISPLAY_NAME` sets the initial label. Use `FIGMA_OAUTH_BASE_URL` to point consent at a test server.
