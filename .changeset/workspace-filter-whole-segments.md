---
---

The filter of workspace requests now compares the whole path segment `status`. No route of a release starts with `status` and continues in the same segment, so every existing route keeps its answer. For a suspended workspace, a path such as `/statuses` now answers that the workspace was not found.
