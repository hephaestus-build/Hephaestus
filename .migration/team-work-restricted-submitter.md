#### 🔴 Stop every role before reviews and jobs store the new attribution reason

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade procedure](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

The previous release cannot read a review or a job that stores `PERSON_ATTRIBUTION_UNKNOWN`.
The stopped upgrade keeps every role of the previous release off while the new release writes that value.

To return to the previous release, follow the [rollback procedure](https://docs.hephaestus.build/admin/upgrade#rollback).
Keep every role stopped until you restore the verified pre-upgrade backup.
Then start the previous release with its signed release lock.
