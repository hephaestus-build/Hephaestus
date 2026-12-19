---
---

The release vulnerability check now holds a short exception for CVE-2026-124747 in the Traefik image and the k3s Helm job image of the one-host platform. Neither image ever starts the affected BusyBox wget. The exception ends on 2026-12-31. The released software does not change.
