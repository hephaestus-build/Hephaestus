---
"hephaestus": patch
---

A review job now stores the number of the attempt that last took it, in a new column of the database. A review accepts the work of an attempt only while the job runs under this number. After the job ended, it still keeps a late transcript of that attempt. Review lists, queue order, counts and costs stay the same.

**Operators:** Stop every role for the upgrade. Run the migration before you start the new release. A server of the previous release does not write the new column.
