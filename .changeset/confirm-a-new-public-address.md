---
"hephaestus": minor
---

An instance now stores the public address that its webhooks and tokens belong to. A server at another address keeps reading GitHub, GitLab, Slack and Outline and keeps posting feedback, but it creates, replaces and removes no webhook there, and it replaces and revokes no stored access token. These changes start again after an instance admin confirms the move on **Instance settings**, on the new card **Public address of this server**. The same card holds the changes again.

The first start on this version stores the address of that server. An instance needs the confirmation when the scheme, host name or port of its public address changes later. A restored backup that stores no address needs it too, because the recovery run then holds the changes. The alert `HephaestusProviderChangesStopped` fires when the changes stay stopped on at least one server for one hour.
