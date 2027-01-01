# ADR 0185: Hephaestus reads a Figma version with the member's own grant, at the member's request

**Status:** Superseded by [0207](0207-figma-connects-to-a-workspace.md)
**Date:** 2026-12-15
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0095](0095-one-adapter-for-each-provider-behind-a-vendor-neutral-spi.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md) (rules 2 and 5)

**Builds on:** [ADR 0080](0080-provider-events-go-to-a-postgresql-inbox.md), [ADR 0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md), [ADR 0167](0167-a-project-has-one-reviews-workflow.md)

## Context

Today a team's Figma work reaches Hephaestus only as bytes that the plugin captures and the member sends (ADR 0165 decision 4, plugin capture).
The source contract declares that evidence a derivation that the client made.
A plugin can also save a named version of the file, and the REST API reads a file at a version id and a set of node ids.
That gives a pinned upstream snapshot, as a checkout at a commit does.

Figma has no installation and no per-file grant. A personal token or an OAuth token acts as one person and reaches every file that person can open.
Figma's terms make each account personal: "Account credentials may not be shared or used by anyone other than the individual to whom they were provisioned."
Plan access tokens are not tied to a person, but only Organization and Enterprise plans have them, and they cannot write comments.
Rate limits are counted for each user, plan and app.
Webhooks need edit access to the file and have caps.

ADR 0095 assumes that a provider reads with the workspace's credential.
The ADR 0165 considered option 1 priced "each person must grant lasting provider access" as a cost.

## Decision drivers

- Evidence is pinned and captured by the server, not supplied by the client, where the provider allows it.
- No credential reaches a review run, the sandbox or a model.
- Only current members read team work. Nothing that Hephaestus writes reaches readers outside the team.
- A member who grants nothing keeps a working path.
- A new provider costs about its adapter (ADR 0095).

## Considered options

1. **Keep plugin capture only.** It costs nothing new. Evidence stays member-supplied, and every review needs the plugin.
2. **A shared Hephaestus Figma account, invited to each file.** Figma accounts are personal, and the account would read every comment on every file. Rejected.
3. **A workspace credential from an admin.**
   - A personal access token reads as the admin, with the admin's files, not the requester's. Figma's terms do not let others use it.
   - A plan access token reads the resources that an organization admin allowlists. Only Organization and Enterprise plans have it. Many teams are on Starter, Professional or Education plans.
   - Neither proves that the requester can open the file.
   - Rejected as the default. A later decision may add plan access tokens for organizations.
4. **A per-member grant, read at the member's request (chosen).** It costs one OAuth consent for each member. A private app reaches only the Figma team or organization that owns it, so members outside it wait for Figma's review of a public app.

## Decision

1. **Figma is a provider in the `submission` family.**
   - `integration/figma` gains a provider kind, `FIGMA`, with a manifest.
   - The family value is `SUBMISSION`. It gates nothing: the team's review setup and the team mentor switch gate team practices.
   - The plugin capture stays outside the kind. It needs no connection, as the 2026-11-27 update of ADR 0095 says.
2. **The workspace connection holds no reading credential.**
   - It is the admin's switch and policy. It may name the workspace's own Figma app (rule 3). Only an active `FIGMA` connection row enables the server read, so ADR 0095 rule 7 holds.
   - Each try of an import request and each poll checks that the connection is still active.
   - When the admin turns the connection off, waiting import requests and opt-ins end with a recorded reason.
3. **A member grant is a person-scoped credential.**
   - The member grants through OAuth, with read scopes only: `current_user:read`, `file_content:read` and `file_versions:read`. The same consent links the Figma identity to the account (ADR 0095 rule 13).
   - **Which app.** By default, the instance's Figma app, which the operator configures once. A private app reaches only the members of the Figma team or organization that owns it. So a workspace whose members sit elsewhere may register its own private Figma app in its connection. Its client secret is encrypted for the row.
   - A grant belongs to one account and one app. A member of two workspaces with two apps grants each app once.
   - `integration.figma` stores the grant and owns the port that resolves it by account and app. `core.auth` completes the link and hands the tokens over through a port in `core.auth.spi`, so `core.auth` imports no `integration` package.
   - The boot check accepts this port in place of a connection credential provider.
   - Tokens are encrypted for their row (ADR 0014). A refresh is serialized for each account and app, because a refresh ends the previous access token.
   - Disconnect and erasure delete the grant, cancel every waiting import request and end every opt-in.
   - When the member leaves a team, the member's waiting import requests and opt-ins for that team end with a recorded reason. The grant stays the member's.
4. **A read happens only at a member's request, and only for a linked work.**
   - A team project links a page, section or frame. The link stores the file key and the node id.
   - A request names a version id of a linked work. It goes through `TeamReviewRequestService`.
   - The server reads that version with the requester's grant. The file key and the node ids come from a stored link of the requesting team project, never from the request. A link of another team in the same workspace does not count.
   - The requester must be a current member of that team at the read. The check runs again at each try of a waiting request (rule 6) and at each poll (rule 7), so a member who leaves stops every read at once.
   - The server keeps only the linked node's subtree. It drops ancestors and component bodies from outside the subtree before it stores, logs or uses anything.
   - The result is a submitted version with entry route `LINK_IMPORT`, source `READ_AS_MEMBER`, normalized by the server, with the Figma version id as its source revision (ADR 0165 decision 4).
5. **The snapshot is the evidence.**
   - A new source kind holds the filtered reply as an upstream snapshot with a pinned identity: file key, version id and node id. The elements are derived from it by the server.
   - A run stages stored rows only (ADR 0090). Nothing reads Figma during a run.
6. **A read that must wait is a recorded request.** A workspace-owned import request keeps the requester, the link, the version, the attempt, the next try and the stop reason. A server-only worker checks the requester's current membership and the connection, and takes the grant at each try. It keeps no token between tries. A failed import creates no version and no review.
7. **Standing use is an opt-in of one member for one link.**
   - A member may opt in to have versions that they name "Review: …" of a linked work picked up.
   - The opt-in is workspace-owned and keeps the team project, the link and the member.
   - Polling reads only the files of that team project's links. It reads file metadata and the version list with that member's grant, never content.
   - Reconcile writes each found version as an inbox row (ADR 0080). Its delivery key holds the link, the member and the version, so two teams that link one file each get their own row.
   - Webhooks are hints at most.
8. **Hephaestus writes no comment to Figma, and no member posts a finding through Hephaestus.**
   - A post by Hephaestus itself is not possible: comments carry the token's user, and plan access tokens cannot write comments.
   - A member's own post of a finding was considered and dropped: it puts Hephaestus's words under a member's name, in front of everyone who can open the file.
   - A Hephaestus widget on the canvas that holds no findings, and opens reviews only for current members, is a later decision.
   - Any control that puts team findings into a Figma file amends ADR 0165 decision 7, which keeps team observations out of shared sources.

### What changes in the amended ADRs

- **ADR 0095, rules 1, 6, 7 and 13.** `FIGMA` is a provider kind in the `submission` family. Its connection holds no reading credential, and a member's grant reads in its place. The link-only identity of rule 13 may carry a read grant.
- **ADR 0095, update of 2026-11-27.** The `figma` package is no longer only a capture package with no provider connection. The plugin capture inside it still needs none.
- **ADR 0165, decision 4.** A Figma link import is a submitted version with route `LINK_IMPORT` and source `READ_AS_MEMBER`.
- **ADR 0165, consequence "no standing provider grant".** It no longer holds for Figma. A member who links Figma gives a lasting grant that refreshes.

The amended ADRs carry this ADR in their `**Amended by:**` line. This section is the one record of the change.

## Consequences

- Good: Figma evidence becomes a pinned upstream snapshot, and the member's one press in Figma asks for a review.
- Good: the person-scoped grant serves any later provider that has no installation model.
- Good: no submission to Figma is needed to start. An organization registers a private Figma app, owned by its Figma team or organization, for its instance or its workspace, with the callback of each of the instance's domains. The members of that Figma team or organization can use the read at once. Staging has its own private app.
- Bad: a member outside the app's Figma team or organization can use the read only after Figma reviews a public app, for example a freelancer whose files sit in their own Figma team. Until then, the plugin capture serves that member.
- Bad: each self-hosted instance registers its own Figma app.
- Bad: `file_content:read` reaches every file of the member. The team project's links in the server are the only limit, and tests guard them.

## Confirmation

- A manifest contract test for `FIGMA`, and the boot check with the person-scoped port.
- A leak test: a component body and a sibling from outside the linked node never reach the stored snapshot, the elements, the staged inputs or the model request. A positive control proves that the raw reply held them.
- A test that a read refuses a file key that no link of the requesting team project names, including a link of another team in the same workspace. It also refuses a node of a linked file that no link names.
- A test that two teams in one workspace that link one file get separate inbox rows, each read with its own member's grant.
- A leave test: the member's waiting request stops at its next try, the opt-in ends, and the next poll reads nothing. Each ends with a recorded reason. The grant stays.
- A test that turning off the connection ends waiting requests and opt-ins with a reason.
- An erasure test: the grant, the opt-ins and the waiting requests go.
- An architecture test that no run, sandbox or model request path reaches the grant port.
- `PracticeReviewModuleBoundaryTest` keeps `figma` out of the practice review core.

## Revisit trigger

- Figma offers an app identity, a per-file grant or audience-scoped comments.
- Plan access tokens reach Starter, Professional or Education plans.
- A second provider needs the person-scoped grant.

## Sources

- [Figma terms of service](https://www.figma.com/legal/tos/), § 2.4(b): each account is personal.
- [Figma OAuth apps](https://developers.figma.com/docs/rest-api/oauth-apps/): draft, private and public apps, review, 90-day tokens, and a refresh that ends the previous access token.
- [Figma plan access tokens](https://developers.figma.com/docs/rest-api/plan-access-tokens/): Organization and Enterprise only, an allowlist of resources, no `file_comments:write`.
- [Figma file endpoints](https://developers.figma.com/docs/rest-api/file-endpoints/): `version` and `ids`, and that `ids` also returns ancestors and used components. This is rule 4's filter.
- [Figma rate limits](https://developers.figma.com/docs/rest-api/rate-limits/): limits for each user, plan and app.
- [Figma webhooks](https://developers.figma.com/docs/rest-api/webhooks/): edit access and caps.

## Update — 2026-12-16: rule 8, Hephaestus in the file

Rule 8 now reads: **Hephaestus is present in a Figma file. Its review shows only on request, to a current member. Hephaestus writes no comment, and no member posts a Hephaestus finding through Hephaestus.**

- The file holds no feedback text, count or state of a review. The one record is the checkpoint of the read route, below.
  Everything stored in a file can be read by everyone who can open it: widget state, annotations, plugin data, comments and version names.
  Figma has no surface on the canvas whose audience is the team.
- A Hephaestus widget is Hephaestus's own presence, without a Figma account. Its card shows the name Hephaestus, its instance host and **Open**.
  - **Open** opens the review in the Hephaestus app, which checks current membership.
  - The card holds the host and an opaque link id. It needs no sign-in, holds no token, makes no network request and shows no state.
  - A widget's code runs only for the person who clicks it, so a state on the card would go stale.
- The plugin panel and the Hephaestus app are the only places that show a review. Both ask the server at read time. The server writes the words.
- **Show in file** in the panel selects the cited nodes and zooms to them. It leaves nothing in the file.
- The plugin stores only opaque ids in shared plugin data, keyed by instance host and link id. It reads them as a hint: another plugin can write them. **Remove from file** deletes them.
- On the read route of this ADR, **Get feedback** saves a version whose name is the fixed text "Hephaestus checkpoint", never the work's title.
  The opt-in of rule 7 picks only "Review: …" versions, so the two do not meet.
  Figma's history keeps the checkpoint, its saver and its time, and cannot remove it. The panel and the privacy page say so.
- Annotations, dev resources and comments written for Hephaestus are not used. A pin on a node shows every reader of the file where the problems are.
- Hephaestus offers no control that posts its words as a Figma comment. A comment that a member writes in Figma, in their own words, is outside Hephaestus.
- The published plugin reaches the instance that a member chooses: `allowedDomains: ["*"]`, `https` only, the host shown on every panel, and a confirmation for a host other than the default. The panel renders server text as text, never as HTML.

The reason: feedback is to come from Hephaestus, not from a member, with no extra Figma account or seat.
Figma offers no author identity for an app, so Hephaestus appears as a widget, and its review stays behind a membership check.
Rule 8 now puts no team finding into a file, so ADR 0165 decision 7 stands unchanged.

Confirmation adds:

- a plugin test that shared plugin data holds only ids;
- a widget test that its synced state holds only the host and the link id;
- a panel test that server text never becomes markup.

The revisit trigger adds: Figma offers a surface on the canvas whose audience is the team.
Sources: [how widgets run](https://developers.figma.com/docs/widgets/how-widgets-run/), [widget state](https://developers.figma.com/docs/widgets/widget-state/), [shared plugin data](https://developers.figma.com/docs/plugins/api/properties/nodes-setsharedplugindata/), [version history](https://help.figma.com/hc/en-us/articles/360038006754), [plugin manifest](https://developers.figma.com/docs/plugins/manifest/), [review guidelines](https://help.figma.com/hc/en-us/articles/360039958914).

## Update — 2026-12-22: rules 2 and 3, no Figma connection

The coordinator decided this update. The read of this ADR is still not built, and no server ever had a Figma connection.

A connection is access that an admin gives for the work of everybody in a workspace.
A member grant is access of one person, so it is no connection.

- **Rule 2 now reads: a workspace has no Figma connection.** An admin turns the read on or off with a setting of the workspace.
  - The setting can name the workspace's own Figma app. Its client secret is encrypted for the workspace.
  - Each try of an import request and each poll checks the setting.
  - When an admin turns the setting off, waiting import requests and opt-ins end with a recorded reason.
- **Rule 3: Accounts stores the grant**, beside the identity that the same consent links.
  - Accounts publishes an interface that resolves the grant by account and app. Work reads Figma through it.
  - The two sentences of rule 3 about `integration.figma` and about the port in `core.auth.spi` no longer hold. The other parts of rule 3 stay.
  - The start check needs no exception for this grant, because it asks only tools that can have a connection.
- **Rule 1: `FIGMA` stays a provider kind with a manifest**, in `work.figma`. Work reads the file, because the work is a team's work item.
- In rules 4 to 7, in "Consequences" and in "Confirmation", read "the connection is active" as "the workspace setting is on".

This update also changes the ADRs that build on rules 2 and 3:

- **ADR 0095, rule 7:** the workspace setting, and not a connection row, records whether a workspace uses the Figma read.
- **ADR 0186, rules 2 and 5:** "a workspace with an active Figma connection" means a workspace whose setting is on.

The reason: a connection without a credential was a special case in every rule that Connections has for connections.
The shared code asked Figma for classes that said only "nothing".

Confirmation: `HeldResourcesTest` proves that the server starts without an answer from Figma.
The code that a linked read would use had no caller, so it is deleted: the client for the file, and the filter for the linked part of it.
The read is still a decision of this ADR. Whoever builds it starts in `work.figma`, with the grant from Accounts.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
No team project links a file, so no link import of team work exists.
