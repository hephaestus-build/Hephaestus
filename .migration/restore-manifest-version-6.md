#### 🔴 Rewrite a retained erasure recovery manifest in version 6

- **When:** after the upgrade
- **Action:** Before a restore with this release, write the erasure recovery manifest in version 6. See [Write the manifest](https://docs.hephaestus.build/admin/erasure-recovery#write-the-manifest).

Version 6 lists privacy facts in the shape of journal objects, not one list per erasure kind. The recovery refuses version 5 and earlier with `MANIFEST_VERSION`, before it changes any data. This affects you only when you restore a database backup with this release.
