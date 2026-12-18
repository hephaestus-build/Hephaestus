---
---

The server image is built with a newer Paketo Java buildpack set. Its startup programs for the Java runtime, Spring Boot and the container launcher are compiled with Go 1.27.5, which fixes the standard library advisories CVE-2026-97044, CVE-2026-97047, CVE-2026-97048, CVE-2026-97049, CVE-2026-97050 and CVE-2026-97053. The CA certificates program still uses Go 1.27.4, because it has no newer release. The Java runtime is the same Liberica build. No operator action is needed.
