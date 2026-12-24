---
"hephaestus": patch
---

For some kinds of database read, the server now builds the SQL once, keeps it and uses it again. Before, the check that hides draft practices prevented this. For other kinds, such as a read with a list of values, the server still builds the SQL each time. What people see does not change.
