#### 🔴 Stop every role before you remove the old feedback composer

- **When:** in the window
- **Action:** Stop all runtime roles and verify your database backup before you upgrade.

The upgrade ends each open run of the old feedback composer.
It removes pending notifications that only the old composer could process.
If a feedback copy still needs readback, the migration stops before it changes the data.
Start the previous release, let it finish the readback, and stop all roles before you try again.
To return to the previous release after the migration, restore the verified backup.
