#### 🔴 Stop every role before the server packages get their final names

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release moves the server classes for the Mentor, the model calls, the runs and the trials of practices to new packages.
The migration Job changes their names in the saved deliveries of the `event_publication` table by itself. You run no SQL.

If the new release does not start, keep every role stopped, correct the cause and start it again. The renames can stay.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the renames.

Logger names change with the packages. A log level setting or a log search with an old package name no longer matches:

- `de.tum.cit.aet.hephaestus.mentor` is `de.tum.cit.aet.hephaestus.mentoring`.
- `de.tum.cit.aet.hephaestus.aimodels` and `de.tum.cit.aet.hephaestus.agentruns` are `de.tum.cit.aet.hephaestus.ai`.
- `de.tum.cit.aet.hephaestus.calibration` is `de.tum.cit.aet.hephaestus.reviews.calibration`.

Do not keep a server of the previous release running after the migration. It writes deliveries with the old names.
The new release cannot read these names, so it never delivers them.
The alert `HephaestusEventPublicationsOverdue` then fires for the listeners with the old names.
