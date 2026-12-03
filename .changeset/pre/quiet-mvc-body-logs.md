---
"hephaestus": patch
---

When you set `org.springframework.web` to DEBUG, several Spring loggers that write request content now stay at INFO. Other DEBUG records can still quote request content. Route mappings are still logged.
