---
"hephaestus": minor
---

An instance now stores the public address that its webhooks and tokens belong to. A server at another address keeps reading GitHub, GitLab, Slack and Outline and keeps posting feedback, but it creates, replaces and removes no webhook there, and it replaces and revokes no stored access token. These changes start again after an instance admin confirms the move on **Instance settings**, on the new card **Public address of this server**. The same card holds the changes again.

The update finds the address by itself in most instances. If the database records no webhook, the first start stores the address of that server. Otherwise the first check of a webhook at the provider stores the address that this webhook posts to, usually a few minutes after the start. If GitLab and Outline no longer have any of these webhooks, an instance admin confirms the address.

Later, an instance needs the confirmation when the scheme, host name or port of its public address changes. A restored backup that stores no address needs it too, because the recovery run then holds the changes. The alert `HephaestusProviderChangesStopped` fires when the changes stay stopped on at least one server for one hour.
