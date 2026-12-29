#### 🔴 Replace practice scripts that a workspace wrote or changed

- **When:** before the window, after the upgrade
- **Action:** Rehearse the migration on a copy. After the upgrade, ask workspace admins to look for stopped practices in **Practice setup**.

The migration gives each unchanged copy of a catalog practice a new version with the workflow of this release.
It stops each practice whose current version has another script, also one that an instance admin wrote in the catalog.
The text and the observations of the practice stay.
While the catalog has a script that an instance admin wrote, it also stops a copy of that practice with an older shipped script.
If an instance admin put the shipped script back after a workspace took theirs, an unchanged copy in that workspace gets the workflow of this release, and only its earlier version keeps the script.
A workspace admin saves new instructions or a workflow, publishes that version, and resumes the practice.
[Switch practice reviews to workflows](https://docs.hephaestus.build/admin/upgrade#switch-practice-reviews-to-workflows) has the steps.
