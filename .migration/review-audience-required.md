#### 🔴 Stop every role before the review audience upgrade

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, and start all roles on the new release.

A server of the previous release can create a review without its audience and the kind of version it reviewed.
The migration gives every existing review both values and then requires them, so the database refuses such a review.
A scan or a trial gets the admins as its audience. Any other review gets the person whose work it reviewed.
The migration keeps every review and its results.
