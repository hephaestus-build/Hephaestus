---
"hephaestus": patch
---

The agent images use minimatch 11.0.12, which fixes three known vulnerabilities in its pattern cache (CVE-2026-141514, GHSA-2mvf-44v5-7m6v and GHSA-49wm-jrhm-7jr8). The Pi agent image and the practice scripts used 11.0.9 before.
