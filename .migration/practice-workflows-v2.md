#### 🔴 Stop every role for the practice workflow upgrade

- **When:** before the window, in the window, after the upgrade
- **Action:** Export custom workflows that use `workflow.json`. Stop all runtime roles before the upgrade. Publish replacement workflows after the upgrade.

The migration ends open reviews. Practices with old workflow packages switch to Standard.
A practice that used a workflow of the catalog also runs the default workflow, until a workspace admin accepts the new one.
To accept it, the admin opens **Practice setup**, selects **Catalog updates** and uses the version on offer.
Workspace admins can use the exports to write TypeScript replacements for their own workflows.
See the [workflow guide](https://docs.hephaestus.build/contributor/write-a-workflow).
