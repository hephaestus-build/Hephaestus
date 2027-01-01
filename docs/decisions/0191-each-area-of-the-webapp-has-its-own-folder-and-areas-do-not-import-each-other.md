# ADR 0191: Each area of the webapp has its own folder, and areas do not import each other

**Status:** Superseded by [0208](0208-the-web-app-groups-code-by-module-and-part.md)
**Date:** 2026-12-19
**Authors:** Hephaestus maintainers

**Related:** [ADR 0188](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md)

## Context

The webapp sorted its code by kind: components, hooks and helpers.
The code of one subject was in three folders, and any component could import any other.
To see what a change to reviews can reach, a reader had to search the whole source.
The server sorts its code by owner (ADR 0188), so the two halves of one feature had different names.

## Decision drivers

- A person who changes one subject must find its code in one place.
- The webapp and the server use the same name for the same subject.
- A wrong import fails a check, not a review.
- The change must not alter what a user sees.

## Considered options

1. **Keep folders by kind, and only check imports.** This costs nothing now. The code of a subject stays in three places.
2. **Move one area at a time.** Each change is small. For weeks, a file can be in either layout, and each open branch meets each move.
3. **Move every area at once with a script.** The change is large but mechanical. The same script moves the open branches.

## Decision

Choose option 3.

- `src/areas/<area>/` holds the components, hooks and helpers of one area.
- The areas are `accounts`, `workspaces`, `connections`, `work`, `practices`, `reviews`, `mentor`, `ai-models`, `operations` and `site`.
  Nine have the name of their server module. `site` holds the public pages and has no server module.
- `src/components`, `src/hooks`, `src/lib` and `src/runtime` are the shared base.
  New code in the base names no product concept. `practice-vocabulary` is the exception: several areas or the extension use its words.
- An area imports only itself and the base. The base imports no area. A route combines areas.
- There is no area for administration. The admin pages of a subject are in the `admin` folder of its area.
- There are no index files. A module imports the file that it needs.

[Bulletproof React](https://github.com/alan2207/bulletproof-react/blob/master/docs/project-structure.md) has the same three rules:
code flows from shared parts to features to the application, features do not import each other, and index files are avoided because they can hinder tree shaking in Vite.
It also gives each feature its own `api` folder. We do not, because the OpenAPI spec generates one client for all areas.

## Consequences

`scripts/baselines/webapp-areas.json` lists 111 exceptions: 107 imports that break the rules, and 4 pairs of folders that import each other.
The move itself adds 13 of them: stories and tests of the base that show words which moved to one area.
After the move the list can only shrink.
The Storybook address of a moved story changes, so an old link to a story no longer opens it.

## Confirmation

`scripts/check-webapp-areas.ts` reads each import and refuses a new one that breaks the rules.

## Update — 2026-12-26: the area `delivery`

Silent mode moved to the server module Delivery, so its cards moved from `operations` to the new area `delivery`.
Ten areas now have the name of their server module.

## Update — 2026-12-27 — Remove the exceptions

The last imports between areas and the last cycles between feature folders are gone.
The check now rejects a violation without consulting a baseline.
It checks imports between areas in tests and stories too.
Routes and integration tests combine areas.

Shared controls live in `src/components/ui/`.
A pattern combines controls for a task that several features share.
The folder under `src/components/patterns/` names the task and sets its group in Storybook.
Practice terms stay in `src/components/practice-vocabulary/`.
Production controls cannot import patterns or practice terms.

## Update — 2026-12-29 — Integrations

Several areas show the same work. A workspace can connect two servers that use the same work numbers.
The reference on the item identifies its source. The workspace alone cannot identify it.

The integration layer sits between shared components and product areas.
Shared components and libraries cannot import integrations.
A tool can use the shared item and citation components. It cannot import another tool.
The area check enforces these boundaries. Routes and hooks own the reads.
The [design guide](../../webapp/DESIGN.md#layers) lists the layers.
