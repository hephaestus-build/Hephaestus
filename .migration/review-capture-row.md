#### 🔴 Stop every role before you migrate practice reviews

- **When:** in the window
- **Action:** Follow the [stopped upgrade procedure](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role before migration.

The migration removes the duplicate file inventory from each review job.
A running attempt can resume from its recorded copy.
If the copy is missing or fails verification, the attempt cannot resume.
To go back, restore the verified database backup from before the upgrade.
