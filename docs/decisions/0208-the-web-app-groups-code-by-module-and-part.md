# ADR 0208: The web app groups code by module and part

**Status:** Accepted
**Date:** 2027-01-01
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0191](0191-each-area-of-the-webapp-has-its-own-folder-and-areas-do-not-import-each-other.md)

## Context

A Review page can show a person, a work item and evidence from several tools.
The sidebar and the browser extension can show the same item.
An area cannot import another area to display that item.
A generic control cannot choose the label or the link for it.

## Decision drivers

- Keep a feature and its data rules together.
- Give each shared product concept one owner.
- Let a tool supply its own labels and previews without a branch for that tool in each page.

## Considered options

1. **Keep the shared vocabulary in the component library.** This makes generic controls depend on product terms and API types.
2. **Register each tool at startup.** Modules can read the registry before startup. A second registration can replace an entry.
3. **Separate shared product views from controls and discover tools by file.** Each new shared subject needs an owner and independent callers.

## Decision

Use option 3. The [design guide](../../webapp/DESIGN.md#layers) maps each responsibility to a folder.
The [module list](../../architecture/modules.tsv) gives each module its parts and shared subjects.

- Put a feature in `src/modules/<module>/<part>/`. Keep management views in the part that owns the task.
- Keep queries, mutations, cache rules and local state in the part. Separate reads can have different access or retry rules.
- A route owns the URL, access checks, redirects and preloads. It calls part hooks to combine modules.
  The route chooses the page state and has no mutation of its own.
- Views take props and callbacks. A view makes no network request.
- Keep a product view with its caller until two independent callers need it.
  Then put the shared display rule in `src/domain/<subject>/`. Give it one owner and no permission or cache rules.
- Keep product terms and API types out of generic components. Keep generic helpers independent of product code.
- Only the lookup modules in `domain/integrations/` use globs to discover tools.
  Each lookup reads the files for one task. Load artwork and previews on demand.
- A tool in `src/integrations/` imports no other tool and no module. A module imports no tool directly.
  The controls and views that one tool adds to a module stay in `modules/context/integrations/<tool>/`.
- A module or a part can import only the modules and parts that its row in the module list names.
  From another module, it can import only the files in the `shared/` folder of a part. Files cannot form a cycle.
  Import the file that owns the export. Keep route files such as `index.tsx` for the router.
- Keep stories and fixtures beside their owner. Derive Storybook groups from the paths.

## Consequences

The sidebar and a Review can use the same item link without a dependency between their features.
A route can combine several results into one error state.
A move can change a Storybook address. Update links to the story with the move.
A new tool must supply the files that each lookup expects.

## Confirmation

`scripts/check-webapp-areas.ts` checks folders, imports, eager imports of tool views and cycles.
It has no list of exceptions.
`scripts/check-presentational-components.ts` checks query imports and hooks in components.
`domain/integrations/registry.test.ts` checks tool discovery.
Reviewers check the callers of a shared view and the access rules for each read.

## Revisit trigger

Revisit the lookup rule if an installation must add a tool without a new client build.

## Sources

- [Bulletproof React project structure](https://github.com/alan2207/bulletproof-react/blob/master/docs/project-structure.md) puts feature composition in the application.
  Our routes combine modules. Our generated client serves all of them.
- [Vite glob imports](https://vite.dev/guide/features.html#glob-import) let each lookup choose between eager imports and lazy modules.

## Already priced and declined

- [Folders by kind](0191-each-area-of-the-webapp-has-its-own-folder-and-areas-do-not-import-each-other.md#considered-options) split one feature across several folders.
- [One area at a time](0191-each-area-of-the-webapp-has-its-own-folder-and-areas-do-not-import-each-other.md#considered-options) makes open branches cross several moves.
