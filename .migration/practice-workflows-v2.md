#### 🔴 Stop every role for the practice workflow upgrade

- **When:** before the window, in the window, after the upgrade
- **Action:** Export custom workflows that use `workflow.json`. Stop all runtime roles before the upgrade. Publish replacement workflows after the upgrade.

The migration ends open reviews. Practices with old workflow packages switch to Standard.
Workspace admins can use the exports to write TypeScript replacements.
See the [workflow guide](https://docs.hephaestus.build/contributor/write-a-workflow).
