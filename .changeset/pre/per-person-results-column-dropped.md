---
"hephaestus": patch
---

The upgrade removes the stored setting of the removed **Per-person results for admins** from each workspace. No release reads it since 1.0.0-rc.24, so the upgrade rolls, and you do not need to do anything. The configuration audit entries that recorded its removal stay.
