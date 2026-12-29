---
"hephaestus": minor
---

**Help**, in the menu under your name, shows which version runs beside **About Hephaestus**. That page links the version to its release notes and shows the commit.

If you run your own server and `deploymentEnvironment` names something other than `production` or `local`, such as `staging`, the app shows that name first in the browser tab and beside its own name at the top of the sidebar. Point at that name to see the version, the commit and when the server started, with links to the release notes and the changes. An instance admin also gets a link to the earlier releases. A build between releases shows its commit instead of a version. The default stays `local`, which shows no name.
