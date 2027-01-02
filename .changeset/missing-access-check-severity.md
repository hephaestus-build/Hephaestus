---
"hephaestus": patch
---

Workspace admins can compare the catalog updates with the practices their workspace adopted and accept selected changes.

**Avoid insecure defaults and over-broad permissions** now covers missing access checks on new entry points.
If callers can read or change other people’s private data without a check, the practice rates the problem as **Major**.
A log of an order ID and status alone does not qualify for **Met**.
For this practice and **Leave the code clean and comment the why**, a **Met** result explains how the code meets the standard.

These practices also clarify what counts in a review.

- **Validate inputs and edge cases at the boundary** identifies which operations on outside values need checks.
- **Avoid crashing on recoverable problems** lists the crash operators that count.
- **Document public API and behaviour changes** defines a separate consumer.
- **Change dependencies deliberately** requires a reason for new direct dependencies and new major versions of direct dependencies.
- **Neutralize untrusted input before a dangerous sink** requires a visible outside source.
- **Record significant decisions and the rationale** explains when a document in the repository can supply the reason.
