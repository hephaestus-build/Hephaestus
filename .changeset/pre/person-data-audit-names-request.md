---
"hephaestus": patch
---

The audit trail of a person-data request now names the request ID for each preview, delivery and erasure request. A delivery entry also says whether it was the first delivery of that preview: a repeat changes nothing and is recorded with `first` set to `false`. The list of delivered records in User settings loads faster for a person with several deliveries.
