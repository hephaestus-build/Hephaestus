---
"hephaestus": patch
---

The instance overview shows the version of the server that answered the request and the result of its last update check.
Use Helm for release history and Kubernetes for rollout status.
The chart no longer gives the server permission to read Pods or ReplicaSets.
Only scheduled backups need a server token to read the two backup CronJobs.
