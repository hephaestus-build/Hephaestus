#### 🔴 Stop every role before you remove the old feedback composer

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, take the final restore point, run the migration, then start every role on the new release.

The upgrade ends each open run of the old feedback composer. The reviews of these runs keep their results and get no new feedback.
It also removes pending notifications that only the old composer could process.
A review that has no results yet goes to the mentor.

You do not have to wait for feedback copies that Hephaestus has not confirmed yet. The new release continues to check them with the provider.

The setting `PRACTICE_REVIEW_COMPOSITION_TIMEOUT` no longer exists. The server ignores it if it stays.
To return to the previous release after the migration, restore the final restore point of this window.
