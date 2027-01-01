---
"hephaestus": patch
---

If an installation has more than one organization, each organization now processes only its own removals at a provider. Before, another organization could take the attempt without access to the connection, and the removal then waited for authorization. The list of open removals also shows an instance admin only the removals of their organization and those without an owner, and a removal that still has an owner elsewhere cannot be released as one without an owner.
