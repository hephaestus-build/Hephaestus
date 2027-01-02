# ADR 0209: A part of the web app reads its own data in a hook or a container, and a view takes props

**Status:** Accepted
**Date:** 2027-01-01
**Authors:** Hephaestus maintainers
**Builds on:** [ADR 0208](0208-the-web-app-groups-code-by-module-and-part.md) (a part keeps its queries, mutations and cache rules)

## Context

ADR 0208 keeps the reads and writes of a feature in its part. It does not say which file of a part can reach the network.
Before it, a route file read the data of its page, or a file in the `hooks` folder of the area read it for the route.
The check allowed a read in an area only in the folders `hooks` and `lib`, which sort by kind and not by part.
So the code of one page was in three places: the route, the folder of hooks, and the part with its views.
Two routes that show the same part each repeated its reads.

## Decision drivers

- A person who changes how a part reads its data finds the read in that part.
- A story renders without a network, and a check can see that.
- A route says what the address means and who can open the page. It stays short.

## Considered options

1. **Keep each read in the route.** The views stay simple. Each route grows with its page, and two routes repeat the reads of one part.
2. **A `hooks` folder in each part.** The check allows it today. A component that reads has no place there, and the folder sorts by kind.
3. **The name of a file says that it reads (chosen).**

## Decision

1. A part is a folder `src/areas/<module>/<part>/`. In a part, three kinds of file can reach the network: a hook, a container and a cache module.
2. A hook is a file `use-*.ts` or `use-*.tsx`. It renders nothing. A provider is the one element that it can return.
3. A container is a file `*Container.tsx`. It has no story.
   A cache module is a file `*-cache.ts`. It holds the options, the keys and the patches that several hooks or routes share.
   It calls no query hook.
4. Each other file in `areas`, `domain` and `components` is a view. A view takes its data as props.
   It does not import the generated client, a query hook, or the loader of a route.
   It imports no container, and no hook or cache module that reaches the network. It can import their types.
5. A route or a container renders a container, or gives it to a view as a node.
6. A story imports no container, and no hook or cache module that reaches the network.
7. A route owns the address, access, redirects, preloading, and a decision that joins several areas. It can call the hooks of areas.
8. A part does not import the app shell. What it needs from the shell comes from the route as a prop.
9. The folders `hooks` and `lib` directly in an area keep their exception until their last file has moved into a part. Put no new file there.

## Consequences

- Good: the reads, the writes and the views of one page are in one folder.
- Good: a file name says whether a story can show the file.
- Bad: a view that needs a container gets it as a node, so its caller has one more prop.
- Bad: the check reads names and imports with patterns. It does not see a fetch through a module that its list does not name.
- The bundle budget names each lazy load by its file. When such a file moves, its entry in `webapp/tools/bundle-budget/accepted-growth/` moves with it.

## Confirmation

`scripts/check-presentational-components.ts` checks rules 1 to 6.
Its test "a part reads through a hook or a container, and a view imports neither" gives each violation and sees the check refuse it.
`scripts/check-webapp-areas.ts` checks rules 8 and 9: it refuses a new import of `app` or `routes` from an area, and a new file outside a part.
Rule 7 is `Not enforced.` Review of a route file catches a mutation or a read that belongs to one part.

## Revisit trigger

- A container that needs a story to be understood.
- A fourth kind of file that must reach the network in a part.
