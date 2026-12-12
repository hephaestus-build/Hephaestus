---
"hephaestus": patch
---

The API description now names the values that a problem's basis carries in its `type`: `introduced`, `worsened`, `duty` and `state`. The generated clients typed them as `IntroducedBasis`, `WorsenedBasis`, `DutyBasis` and `StateBasis`, which the server never sends. The server and its answers do not change; a client that checks the old names must use the new ones.
