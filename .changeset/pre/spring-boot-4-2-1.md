---
"hephaestus": patch
---

The server runs on Spring Boot 4.2.1, Spring Security 7.2.1 and Spring Framework 7.1.1. These releases fix the Spring security advisories of 17 December 2026. Install the new release. No other operator step is necessary.

Two behaviors change. Tomcat sends a relative `Location` header on a redirect. A trace span of a successful request carries no status, where it carried `OK` before. If a dashboard or alert filters on the span status `OK`, filter on `ERROR` instead.
