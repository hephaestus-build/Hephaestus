---
"hephaestus": patch
---

The server keeps the SQL that it makes for a database read, and uses it again for the next read of that kind. Before, the check that hides draft practices made the server build this SQL again for each read. What people see does not change.
