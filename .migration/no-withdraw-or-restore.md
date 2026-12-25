#### 🔴 Stop every role before the commands on feedback cards go

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Remove `practice_card_commands_total` and `HephaestusCardCommandsRefused` from your own dashboards and alert rules.

Nobody withdraws or restores feedback by hand any more, and people confirm no commands on the cards of their feedback.
The migration Job closes each command that is still open with the state `ENDED`. You run no SQL.
The database then refuses the state `PENDING`, which the previous release writes when a person confirms a command.

A withdrawal or a restore that waits for GitHub or GitLab goes on after the upgrade, with the deadline that it had.
The same is true of a copy whose posting a person confirmed with **Post these exact words**.
If it still waits and its first write starts within two hours of that confirmation, the new release posts it after the usual checks.
Those checks can still withhold it.
Feedback that was withdrawn stays withdrawn, and nobody can restore it on the new release.
If you must restore feedback, do it on the previous release before the window.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
