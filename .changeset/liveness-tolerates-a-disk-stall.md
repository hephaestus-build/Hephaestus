---
"hephaestus": patch
---

Kubernetes now restarts a server that fails its health check only after about two minutes. Before, a stall of the node's disk of about 45 seconds could restart the server, and the running reviews lost an attempt. A server that hangs also restarts later than before. A server that does not answer still goes out of service within seconds.
