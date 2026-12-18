---
"hephaestus": minor
---

You can sign in with a connected Figma account. If you already use Hephaestus, sign in as usual and connect Figma in User settings first.

By default, a first Figma sign-in cannot create a new account. To allow it, set `config.figma.allowAccountCreation` to `true` in the Helm values.

An instance whose only sign-in provider is Figma passes the sign-in readiness check only while that setting is on.

An admin cannot disable or delete a Figma provider that is the last way to sign in, while account creation is on or an active account has connected Figma.
