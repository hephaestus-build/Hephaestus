# React expert: decisions for Hephaestus

This file records what a `/ui-sdk-expert-review` triage decided about our UI SDK code in `webapp/src/`.
The expert never reports a "Settled" item again, and it checks whether a "Known and open" item is fixed.

## Settled

## Known and open

- `input-group.tsx`, not measured: on a touch screen, the larger press area of an `xs` button can reach past the frame of the group. A field without space beside it can then make the page wider.
- `input-group.tsx`: the rule for a `Kbd` at the end uses a negative margin and can reach past the frame. No caller has a `Kbd` there.
