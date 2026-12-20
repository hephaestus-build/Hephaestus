---
---

No effect on the product. The Kubernetes legs and the chart upgrade load their k3s node image from the Actions cache, and their clusters read Docker Hub images through mirror.gcr.io first, so a Docker Hub rate limit is less likely to fail them.
