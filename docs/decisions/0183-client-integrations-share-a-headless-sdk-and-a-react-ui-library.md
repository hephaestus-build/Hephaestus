# ADR 0183: Client integrations share a headless SDK and a React UI library

**Status:** Accepted
**Date:** 2026-12-09
**Authors:** Felix T.J. Dietrich

**Builds on:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md) (installed clients), [ADR 0072](0072-few-dependencies-owned-slivers-kept-foundations.md) (few dependencies), [ADR 0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md) (the public API contract), [ADR 0113](0113-the-mobile-apps-are-native-clients-of-the-server-api.md) (native clients of the server API), [ADR 0135](0135-every-client-and-channel-uses-one-hephaestus-api.md) (one API for every client)

**Relates to:** [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), [ADR 0171](0171-ui-sdk-replaces-base-ui.md)

## Context

In this ADR a **client** is an app that shows Hephaestus: the web app, the Chrome extension and the Figma plugin, and later Apollon and IDE integrations.
The two native apps of ADR 0113 are clients too, but they are not written in TypeScript.
Each TypeScript client today owns its own copy of what the others also need.
At the time of this decision, the web app, the extension and the Figma plugin each generated their own HTTP layer from `server/openapi.yaml`, with their own date handling. Nothing imports the Figma plugin's copy, so the first step deletes it.
Status and outcome words exist in the web app's registries, in the extension, and in the Figma plugin.
A fact that exists twice drifts, and a client that drifts shows a claim that the server would not make.

The real constraint: the server owns the domain, and a client is a shell.
A client adds a host adapter (a page, a canvas, a window) and a composition.
It adds no shape, no word and no rule of its own.

## Decision drivers

- One wire contract. A change to an endpoint is one diff in the spec and in one generated API.
- One home for each fact, so that no client can disagree with another.
- A boundary that a check enforces: code that runs in a worker, a Figma sandbox or Node must not need React or CSS.
- Few packages and few dependencies (ADR 0072). A seam needs a dependency difference behind it.
- A package that another repository can use later, without a rewrite.

## Considered options

1. **Each client generates and owns its HTTP layer, and shares nothing else (today).** No coupling between clients. Cost: three copies of the generator output, three date policies, and a word that a client can say differently from the web app.
2. **The extension and the plugin import the web app.** One copy of the code. Cost: an installed client then depends on the web app's routes, aliases and build. The extension's `@/` aliases into `webapp/src` show this cost today.
3. **One package with subpaths.** One name. Cost: the rule "headless code never imports React or CSS" rests on a lint rule alone, and a consumer without React (a script, a CLI, a native bridge, a third party) installs React peers that it cannot use.
4. **Three packages: a generated client, a UI library and an SDK for installed clients.** Cost: the client package and the SDK both answer "how do I talk to Hephaestus", so nobody can predict which one holds a function. The web app also needs the SDK's view models, so the SDK becomes a layer over the client package with no dependency difference behind it. Rejected.
5. **Two packages, split by one rule: does the code import React or CSS? (chosen).** This is the split of `@tanstack/query-core` and `@tanstack/react-query`. The package is named SDK, not client, because "client" already means an app, and the package holds the whole headless toolkit.

## Decision

Option 5. The packages live in `packages/` under the `@tumaet` scope, each name with a `hephaestus-` prefix, because TUM AET projects share the scope. They are publishable by design, and they are not published.

1. **The Hephaestus SDK, `@tumaet/hephaestus-sdk` (`packages/sdk/`), is headless.** It imports no React and no CSS, and it runs in a browser, a worker, a Figma sandbox and Node. Today it holds the generated API with its types, SDK functions, date transformers and zod schemas. Its target also covers client session and sign-in, submit, review status, feedback view models, problem types, the vocabulary words, host ports and the conformance suite.
   - Hand-written domain modules live beside `src/generated/`: `src/session`, `src/submission`, `src/review`, `src/vocabulary` and `src/conformance`. Later pull requests add them.
   - `src/generated/` is generated from `server/openapi.yaml` for every tag, and it is never edited by hand. It has the types, the client, one SDK function for each operation with Date transformers, and the zod schemas. It has no TanStack Query code. The webapp imports it as `@tumaet/hephaestus-sdk/generated/...`.
   - The `exports` map of the package decides the import paths, not the folder layout. `generated/*` maps to `src/generated/*.ts`. Each operation keeps its own module (`generated/sdk/<operation>.gen`), so a bundler loads only the operations that a page calls. A domain module adds its own export, such as `./session`.
   - The SDK has no second output with ISO strings. A runtime that serialises across a message boundary parses each message with the generated zod schemas, which turn ISO strings back into `Date` values. The extension keeps its own generated client (`extension/src/api`) until slice P6 (rule 9).
2. **The Hephaestus UI library, `@tumaet/hephaestus-ui` (`packages/ui/`), holds everything that is React or CSS.** It holds the tokens, the shared styles and the brand marks. It also holds the generated TanStack Query factories, in `src/generated/query`. Hey API writes them for `@tanstack/react-query`, so they import React, and they cannot live in the SDK.
   - The generator config has one more output for them. Each operation has its own module, exported as `@tumaet/hephaestus-ui/query/@tanstack/react-query/<operation>.gen`, so a page loads only the factories that it calls.
   - The output imports the SDK by its package specifier (`@tumaet/hephaestus-sdk/generated/...`), never by a relative path. Hey API writes a copy of the client, the types and the SDK functions beside the factories, so `scripts/api-generator/package-imports.ts` deletes the copy and rewrites the imports after generation.
   - Later pull requests add the primitives on UI SDK, the product components, the React hooks over the SDK, the story host frames and the one Storybook.
3. **The words for server codes live in the SDK (`/vocabulary`), and the components that show them live in the UI library.** The server sends a code with its parameters and a fallback text (ADR 0135 rule 7). The vocabulary is generated from the server's message catalog, and only UI chrome words, such as a button label, are written by hand. A headless consumer can render a code too. Model-written feedback is content and stays the server's.
4. **The graph is `ui → sdk`.** Today only `webapp/` depends on both packages. `extension/` and the docs site take the tokens and the brand marks from the UI library. The target is that `extension/` and `figma-plugin/` depend on both: the Figma plugin in slice P5 and the extension in slice P6 (rule 9). Nothing imports a client, and a client never imports another client.
5. **The native apps are consumers of the SDK's contract and the vocabulary.** They use the same API and the same catalog. From slice P2 they take the vocabulary as generated source. They use no TypeScript package.
6. **One home for each fact, and a move never leaves a copy.** Each file has one home at every commit. A move deletes the old file in the same commit.
7. **The headless rule is enforced twice, and without an exception** (`gate:sdk-headless`):
   - `packages/sdk/.oxlintrc.json` forbids imports of `react`, `react-dom`, `@tanstack/react-*` and style sheets.
   - A gate walks the resolved dependency closure of `packages/sdk` in `pnpm-lock.yaml` and fails when React, `@types/react`, `@tanstack/react-*` or a package that needs React appears in it, or when the manifest declares a `style` field.
   - pnpm alone does not hold the rule, because `pnpm-workspace.yaml` hoists `react` publicly, so an undeclared import still resolves.
8. **Publishable by design.** A public type of a package names no workspace-only type, path or alias. Each package stays `private` and unpublished. A release to npm needs the maintainer's decision.
9. **The order of delivery**, with the name of each slice:
   1. **P1:** the SDK with its generated output, the UI package with the generated query factories, and this ADR. Only the web app switches. The extension and the integration SDK do not switch in this slice.
   2. **P0:** the server sends codes on the host and extension DTOs, with the `Idempotency-Key` header (ADR 0135 rule 6) and a server test for the conformance fixtures.
   3. **P2:** the vocabulary, generated from the catalog, in the SDK.
   4. **P3:** the UI library, by moving components out of the web app, with the one Storybook.
   5. **P4:** the domain layer in the SDK. The integration SDK of the Figma branch moves into it and switches to the generated SDK functions. It is not on `main` yet.
   6. **P5:** the Figma plugin, written in React on these packages.
   7. **P6:** the extension's migration to the packages.
   8. **P7:** the server drops its display-text fields for clients.
10. **A self-hoster builds the Figma plugin for their own instance.** Figma's `networkAccess` is static, so the build takes the instance origin as input, and the admin guide gives the steps.

## Consequences

- Good: an API change shows in one generated API for the SDK and one for the query factories, and the date policy is explicit in the import path.
- Good: a new client costs a shell, not a stack.
- Good: a script or a third party can install the SDK without React.
- Good: Apollon or an IDE integration can use the packages later without a rewrite.
- Bad: the generator writes the query factories with a copy of the SDK files, and one owned step deletes the copy. A Hey API change to those imports fails the test of that step.
- Bad: a change to `packages/sdk/` selects every local check. A change to `packages/ui/` selects the local checks of every tree that builds its source. In CI, both select the web app, extension, image, browser and tooling legs.
- Bad: until the extension migrates, it keeps its own generated copy, so the number of copies falls by steps.
- Bad: a type that a package exports cannot name a workspace-only type, which costs a little care.

## Confirmation

This ADR enforces rules 1, 6 and 7:

- `scripts/api-generator/operation-modules.test.ts` checks that the SDK output and the query output each have one module for each operation, and that the SDK output has no TanStack Query module.
- `scripts/api-generator/package-imports.test.ts` checks that the query output holds only query modules and that every import of the SDK names its package.
- `scripts/ci-contract.test.ts` and `scripts/assert-generated-clean.ts` hold `packages/sdk/src/generated`, `packages/ui/src/generated/query` and the extension's client to a clean regeneration in CI.
- `scripts/ci-contract.test.ts` also holds the sources of each workspace dependency of the web app in the CI path filters for the web app, the server image, the browser suite and the tooling.
- `gate:sdk-headless` (`scripts/check-sdk-headless.ts`) and the lint rule of `packages/sdk/.oxlintrc.json` hold rule 7. The gate's test uses a fixture lockfile with React added through a dependency, and expects a failure.
- `vp run check:affected` runs every check for a change in `packages/sdk/`.

Rules 2 to 5 and 8 are not enforced yet. Slice P3 adds the boundary of the UI library: an app never deep-imports another app. Until then, review catches a copy of a fact, and a workspace-only type in a public API.

## Revisit trigger

- A runtime cannot parse its messages with the zod schemas and needs ISO-string types from the SDK. Then price a second package before a second output of the SDK.
- A second repository asks to use a package. Then publish it, and price the release process.
- The web app and a headless client both need TanStack Query options. Then price a Hey API plugin for `@tanstack/query-core`, which would let the factories move into the SDK.

## Sources

- [TanStack Query](https://tanstack.com/query/latest/docs/framework/react/overview): the same split, a framework-agnostic core and a React adapter, with the adapter depending on the core. This sets the dependency rule of option 5.
- [pnpm workspaces](https://pnpm.io/workspaces): a `workspace:*` dependency links a package from the repository, so an app imports a package without a publish step. This sets the "private, but publishable by design" shape of rule 8.
