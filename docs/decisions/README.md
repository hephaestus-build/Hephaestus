# Architecture decisions

## Index

The [last revision before this cleanup](https://github.com/hephaestus-build/Hephaestus/tree/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions) contains the removed records.
Its commit is `98725d8322e5a28e0f53a53ece1312fec810f5c2`.
Use the number to find a decision in that revision.
ADR 0051, 0125 and 0197 are in the [revision before ADR 0202](https://github.com/hephaestus-build/Hephaestus/tree/5a87a060a797a95c9249df1fd1a906b575acff8a/docs/decisions).
The [author guide](#how-we-write-adrs) explains how to change a record.

### Decisions in force

For a proposal with an implementation, the entry covers the part in use. The proposal status still applies to the rest.

- [0010](0010-outbound-oauth-state-handrolled.md) Hand-roll OAuth state for outbound per-workspace integrations.
- [0014](0014-per-row-aes-gcm-aad-binding.md) Per-row AES-GCM AAD binds ciphertext to record identity.
- [0018](0018-pg-partman-for-auth-event-partitioning.md) Use pg_partman to maintain auth event partitions.
- [0027](0027-dialog-lifetime-and-where-a-write-outcome-lands.md) Dialog lifetime, and where a write's outcome lands when the dialog is gone.
- [0028](0028-source-synced-practice-catalog.md) Source-synced practice catalog with sparse instance overrides.
- [0043](0043-gradle-java-build.md) Gradle owns the Java build.
- [0046](0046-heph-follows-its-model-not-a-workspace-switch.md) Hephaestus follows its model, not a workspace switch.
- [0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md) Installed clients sign in with a PKCE handoff to their own revocable session.
- [0049](0049-browser-extension-report-in-the-page.md) The browser extension shows its report in the page and confirms changes in its own window.
- [0054](0054-practice-visuals-and-guides.md) Practice visuals and guides are themeable inline SVG and Markdown.
- [0064](0064-one-evidence-contract-for-every-producer.md) One evidence contract for every result producer.
- [0067](0067-the-server-image-builds-with-buildpacks-and-cds.md) Test the server image with its startup cache under the deployment JVM options.
- [0071](0071-every-user-visible-failure-is-observable.md) Every user-visible failure is observable, through one first-party pipeline.
- [0072](0072-few-dependencies-owned-slivers-kept-foundations.md) Few dependencies — own a sliver, keep a foundation.
- [0075](0075-a-transaction-is-one-use-case-and-talks-to-nothing.md) A transaction is one use case and talks to nothing.
- [0076](0076-reads-are-shaped-like-the-screen.md) Reads are shaped like the screen, entities are for writes.
- [0078](0078-lifecycles-are-explicit-and-rigor-follows-the-damage.md) Lifecycles are explicit, and rigor follows the damage.
- [0079](0079-one-agent-system.md) One agent system: one sandbox per subject on agent-sandbox, PostgreSQL as the only brain.
- [0080](0080-provider-events-go-to-a-postgresql-inbox.md) Provider events go to a PostgreSQL inbox, and the server receives them.
- [0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md) One server role runs Hephaestus, and agent work runs in sandboxes that reach only the server.
- [0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) Each purpose uses one governed model within the member's AI choice, and every model call is counted.
- [0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) Every statement on workspace data binds its workspace, and a shared mirror binds it through the monitored scope.
- [0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md) An observation has one of four outcomes, holds one current claim while its sources stay unchanged, and standing reads the newest decision.
- [0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) A practice review stages, seals, then composes, and each stage records why it stops.
- [0090](0090-a-review-cites-only-captured-bytes-and-admission-verifies-each-citation-once.md) A practice review cites only bytes that the server captured, admission verifies each citation once, and Hephaestus keeps the verdict, not the bytes.
- [0091](0091-the-signed-helm-chart-is-the-only-supported-deployment-and-one-host-runs-it-on-k3s.md) The signed Helm chart is the only supported deployment, and one host runs it on k3s.
- [0092](0092-ci-builds-each-image-once-a-release-signs-one-lock-and-hosts-pull-it.md) CI builds each image once, a release signs one lock that names it, and hosts pull that lock.
- [0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) Members see activity, and a workspace can publish its public work.
- [0094](0094-a-provider-mirror-changes-only-on-a-definitive-answer-and-a-tombstone-is-not-an-erasure.md) A provider mirror changes only on a definitive provider answer, and a tombstone is never an erasure.
- [0095](0095-one-adapter-for-each-provider-behind-a-vendor-neutral-spi.md) Each provider has one adapter behind neutral contracts.
- [0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md) Stop the previous release for the 1.0 upgrade. The upgrade floor is 1.0.0-rc.31.
- [0097](0097-product-feedback-becomes-a-github-issue-and-only-the-reporters-tick-and-a-code-gate-make-it-public.md) Product feedback becomes a GitHub issue, and only the reporter's tick and a code gate make it public.
- [0098](0098-each-email-is-one-outbox-action-and-is-sent-at-most-once.md) Each email is one outbox action that the deciding transaction enqueues, and Hephaestus sends it at most once.
- [0099](0099-aggregates-own-their-lifecycle-and-module-boundaries.md) Each module owns its aggregates, declares its dependencies, and changes a lifecycle only through the aggregate.
- [0100](0100-the-server-serves-the-web-app.md) The server serves the web app.
- [0101](0101-a-connection-cannot-adopt-an-upstream-resource-whose-removal-is-unresolved.md) A connection cannot adopt an upstream resource whose removal is unresolved.
- [0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md) The public API grows only by addition, and every client tolerates what it does not know.
- [0104](0104-the-system-key-and-the-signing-key-rotate-without-a-stop.md) The system key and the signing key rotate without a stop.
- [0105](0105-generated-text-carries-a-signed-provenance-record.md) Generated text carries a signed provenance record.
- [0109](0109-the-server-compiles-tests-and-runs-on-java-25.md) The server compiles, tests and runs on Java 25 LTS.
- [0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) A workspace admin's MCP client configures practices through the workspace MCP endpoint.
- [0111](0111-the-docs-site-is-a-static-fumadocs-build-on-astro.md) The docs site is a static Fumadocs build on Astro.
- [0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) A trial can test a draft before activation. A trial is optional.
- [0119](0119-a-workload-trained-aot-cache-needs-a-build-design-before-the-server-image-ships-it.md) A workload-trained AOT cache needs a build design before the server image ships it.
- [0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) A composer on a shared thread writes feedback on the work, and it cannot read private data.
- [0122](0122-a-copy-on-the-work-that-misses-its-deadline-is-withheld.md) A copy on the work that misses its deadline is withheld.
- [0123](0123-slack-is-a-channel-into-the-one-conversation.md) Slack is a channel into the one conversation.
- [0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) Hephaestus gives practice feedback with a conversation, and practices are the unit.
- [0126](0126-a-person-has-one-relationship-and-a-personal-space.md) Personal records belong to the account. Sponsorship requires an explicit choice.
- [0127](0127-every-record-and-route-resolves-to-concrete-readers.md) Every record and route resolves to concrete readers.
- [0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md) A derived record keeps its basis, and revocation travels by generation.
- [0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) A practice has a portable identity, and growth counts independent pieces of work.
- [0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) A person has one mentoring history. Each turn has one work context.
- [0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md) Personal records are written by the person's act or noted from their own words.
- [0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) A check-in is an agreed contact with a scope.
- [0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) The authorization recheck runs at three boundaries, with two authorization generations.
- [0135](0135-every-client-and-channel-uses-one-hephaestus-api.md) Every client and channel uses one Hephaestus API.
- [0137](0137-on-request-is-a-feedback-mode.md) On request is a feedback mode.
- [0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md) Domain modules own the rules. Agent modules run the work.
- [0140](0140-privacy-facts-go-to-a-journal-and-a-restore-reapplies-them.md) Privacy facts go to a journal with a copy in object storage, and a database restore reapplies them.
- [0141](0141-research-datasets-build-on-the-research-module.md) Build research datasets from permitted fields in the research export.
- [0142](0142-a-maintainer-signs-a-manual-release-check-and-an-offline-simulation-checks-contact.md) A maintainer signs the release check after reading the results.
- [0145](0145-pi-runs-every-agent-loop-behind-the-pi-runtime-interface.md) Pi runs every agent loop behind the Pi runtime interface.
- [0146](0146-pi-is-pinned-and-upgraded-through-contract-tests-and-pi-durable-stays-declined.md) Pi is pinned to one exact version, upgrades pass the runtime contract tests, and Pi Durable stays declined.
- [0147](0147-capacity-degrades-gracefully-and-a-question-is-never-refused-for-load.md) Give an interactive question priority over a queued digest when capacity returns.
- [0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) An outcome renders from rows, as an item card or a citation token.
- [0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) Each external write has one delivery key, and is read back, never retried blindly.
- [0154](0154-a-conversation-stores-no-output-of-a-context-tool.md) Store a note in place of each context tool output.
- [0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) The mentor core keeps what the person saves, and each answer shows what it used.
- [0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md) The mentor orders commitments per person and answers per request.
- [0160](0160-a-sealed-review-hands-off-to-the-mentor.md) A sealed review hands off to the mentor.
- [0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md) A verified Slack DM can use personal context with a grant.
- [0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) The mentor builds a context packet from current source refs.
- [0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) A team reviews immutable submitted versions within its own scope.
- [0167](0167-a-project-has-one-reviews-workflow.md) A project has one Reviews workflow.
- [0170](0170-a-browser-assistant-fills-in-a-page-and-only-the-person-presses-a-control-that-saves.md) A browser assistant can fill in the person's page, and only the person presses a control that saves.
- [0171](0171-ui-sdk-replaces-base-ui.md) UI SDK replaces Base UI.
- [0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) An admin's MCP client reads how Hephaestus performs, and explains one review only with consent.
- [0174](0174-a-change-fails-on-the-advisories-it-introduces-and-a-release-fails-on-every-advisory.md) Check new and overdue findings on a change. Check the full release against the release policy.
- [0175](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md) An editor host pairs in one click: the member approves the request by its id and picks the code the host shows.
- [0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) AI processing is authorized for each purpose under the tightest rule.
- [0182](0182-a-review-opens-on-the-exact-version-across-hosts.md) A review opens on the exact version across hosts.
- [0184](0184-feedback-retention-deletes-a-lineage-when-its-newest-revision-expires.md) Feedback retention deletes a lineage when its newest revision expires.
- [0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) One account identifies a person across workspaces.
- [0189](0189-postgresql-19-is-the-release-baseline-and-the-operator-upgrades-a-bundled-cluster.md) PostgreSQL 19 is the release baseline, and the operator upgrades a bundled cluster.
- [0190](0190-a-change-is-judged-against-the-advisory-snapshot-that-it-pins-and-a-release-against-the-newest-advisories.md) A change is judged against the advisory snapshot that it pins, and a release against the newest advisories.
- [0193](0193-reviews-judges-the-mentor-speaks-and-delivery-acts.md) Reviews judges, the Mentor speaks, and Delivery acts.
- [0195](0195-one-starting-schema-at-1-0-0-rc-31-replaces-the-released-changelogs-before-it.md) One starting schema at 1.0.0-rc.31 replaces the released changelogs before it.
- [0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md) A Mentoring Plan is shared, and Hephaestus writes first only after the person's yes.
- [0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) Practices are edited in Hephaestus, and no repository edits them.
- [0200](0200-a-workspace-is-a-path-on-the-instance-host-and-has-no-host-of-its-own.md) A workspace is a path on the instance host and has no host of its own.
- [0201](0201-the-overview-shows-the-work-first-and-gives-nobody-a-position.md) The overview shows the work first and gives nobody a position.
- [0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) Admins see what Hephaestus does, and only a conversation with the Mentor is private.
- [0203](0203-a-review-is-one-workflow-file-and-the-server-refuses-only-rights-identity-shape-and-false-quotes.md) A review is one workflow file, and the server refuses only rights, identity, shape and false quotes.

- [0204](0204-each-code-import-belongs-to-one-connection.md) Each code import belongs to one connection.
- [0205](0205-work-shows-the-work-and-puts-no-number-beside-a-person.md) Work shows the work and puts no number beside a person.
- [0206](0206-the-application-connection-checks-sql-and-postgresql-enforces-row-scope.md) The application connection checks SQL and PostgreSQL enforces row scope.
- [0207](0207-figma-connects-to-a-workspace.md) Figma connects to a workspace.
- [0208](0208-the-web-app-groups-code-by-module-and-part.md) The web app groups code by module and part.
- [0209](0209-a-part-of-the-web-app-reads-its-own-data-in-a-hook-or-a-container-and-a-view-takes-props.md) A part of the web app reads its own data in a hook or a container, and a view takes props.
- [0210](0210-the-server-has-twelve-modules-and-each-uses-only-lower-ones.md) The server has twelve modules, and each uses only lower ones.

### Not built yet

These records describe future work. A project can have some parts in place before the full decision applies.

- [0113](0113-the-mobile-apps-are-native-clients-of-the-server-api.md) The mobile apps are native SwiftUI and Jetpack Compose clients of the server API.
- [0114](0114-one-store-app-signs-in-to-any-instance-by-its-address.md) One store app for each platform signs in to any instance by its address, through a claimed HTTPS redirect and a checked issuer.
- [0115](0115-the-mobile-apps-release-with-the-stores-own-tools.md) The mobile apps build and code-sign in GitHub Actions with the stores' own tools, and release on a version line of their own.
- [0116](0116-a-push-is-one-web-push-message-from-the-instance.md) A push is one encrypted Web Push message from the instance, sent at most once from the outbox, and it says only that something is ready.
- [0117](0117-the-store-apps-receive-push-through-one-stateless-relay.md) The store apps receive push through one stateless Web Push relay of the publishing organization.
- [0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md) Learning travels as the person's own words to authorized workspaces.
- [0136](0136-a-persons-own-assistants-get-a-member-mcp-endpoint-in-1-x.md) A person's own assistants get a member MCP endpoint in 1.x.
- [0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md) The contact policy decides whether Hephaestus may interrupt a person now.
- [0143](0143-voice-is-speech-to-speech-under-server-control-in-1-x.md) Voice is speech-to-speech under the server's control, in 1.x.
- [0144](0144-a-call-stops-within-a-bound-or-its-route-stays-off-in-1-x.md) A call stops within a stated bound when access ends, or its route stays off, in 1.x.
- [0148](0148-actions-need-an-approval-bound-to-a-digest-and-1-0-reserves-only-their-names.md) Actions on a person's behalf need an approval bound to a digest, and 1.0 reserves only their names.
- [0149](0149-a-delivery-experiment-draws-only-unprompted-contact-per-person-and-per-decision.md) A delivery experiment draws only unprompted delivery decisions, per person and per decision.
- [0152](0152-a-distress-hold-on-contact-is-a-decision-for-after-1-0.md) A distress hold on contact is a decision for after 1.0.
- [0173](0173-hephaestus-claims-that-a-practice-was-applied-only-on-later-work-it-can-see-and-otherwise-asks-waits-or-stays-silent.md) Hephaestus claims that a practice was applied only on later work it can see, and otherwise asks, waits or stays silent.
- [0179](0179-an-expectation-records-what-a-workspace-asks-of-people-apart-from-practices-goals-and-assignments.md) An Expectation records what a workspace asks of people, apart from practices, goals and assignments.
- [0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) A workspace ends on one date, and its archive stays readable.

### Earlier decisions with open questions or rules to preserve

Later decisions replaced these designs. Check the point below before you remove a record.

- [0022](0022-observation-presence-assessment-and-schema-cleanup.md) A committed secret and the effect of a person’s answer on later feedback.
- [0044](0044-email-is-a-notification-transport.md) Redaction of unsubscribe links in reverse proxy logs.
- [0052](0052-activity-sorts-by-contributions-and-can-be-public.md) Notice and privacy assessment for a public audience.
- [0055](0055-practice-scripts-use-one-result-contract.md) Why an invalid script never falls back to the built-in one, and why a script has no model credential.
- [0068](0068-reviews-and-heph-run-on-one-agent-runtime.md) Attempt signing keys, rotation and revocation.
- [0102](0102-sync-status-hints-use-postgresql-notifications.md) Why each PostgreSQL listener keeps its own connection, and why no broker returns.
- [0191](0191-each-area-of-the-webapp-has-its-own-folder-and-areas-do-not-import-each-other.md) Why the web app keeps areas apart. ADR 0208 replaces the folder rules.
- [0198](0198-the-server-has-ten-modules-and-each-rule-has-one-owner.md) Which module locks first when a result is withdrawn. ADR 0210 replaces the ten modules.

- [0194](0194-a-workspace-has-one-source-control-tool-at-a-time.md) Why repository access must name its connection.

## These are repo-only, not on the docs site

`docs/decisions/`, `docs/auth-architecture.md` and `docs/auth-glossary.md` are outside the three guides that the docs site reads.
They never appear on [the site](https://docs.hephaestus.build/).
This is a decision.
They use internal class names, the pull request that changes the code also changes them, and their reader has the repository open.

- **Link an ADR by absolute GitHub URL from a published page.** Use `https://github.com/hephaestus-build/Hephaestus/blob/main/docs/decisions/<file>.md`. A relative `../decisions/…` link from `docs/user/`, `docs/contributor/` or `docs/admin/` resolves to nothing on the site, and `onBrokenMarkdownLinks: 'throw'` fails the docs build. Relative links between files in this directory are correct.
- **An operator fact does not live only here.** If a self-hoster must do a step, the Admin Guide (`docs/admin/`) owns it, and the ADR links to it.

## How we write ADRs

The rules come from [Nygard](https://www.cognitect.com/blog/2011/11/15/documenting-architecture-decisions), [MADR 4](https://github.com/adr/madr/blob/4.0.0/template/adr-template.md), Olaf Zimmermann's guidance on [creating](https://ozimmer.ch/practices/2023/04/03/ADRCreation.html) and [reviewing](https://ozimmer.ch/practices/2023/04/05/ADRReview.html) ADRs, and the [AWS ADR process](https://docs.aws.amazon.com/prescriptive-guidance/latest/architectural-decision-records/adr-process.html).
Copy [the template](0000-template.md) and use the next free number.
Add one line to the [index](#index).

### Shape

- **One decision per ADR.** The title states the decision as a sentence.
- **Context** gives the forces and the real constraint in a few sentences. Do not tell the story of an incident or list run numbers.
- **Considered options** give the real cost of each option. Never add an option that cannot work only to make the chosen one look good. Rejected options stay forever, so that nobody proposes them again without a new reason.
- **Decision** is a set of rules that a reviewer can check against a diff. Detailed design goes to a contributor page, and the ADR links it.
- **Consequences** include the bad ones.
- **Confirmation** names the test, ArchUnit rule or CI gate that fails when the code breaks the decision. If nothing checks it, write `Not enforced.` and say what review catches it. MADR 4 calls this section Confirmation.
- **Revisit trigger** names a signal that we can observe.
- **Sources** name one to three trusted sources and what each one changes in the decision: a standard or RFC, the official docs of the tool, a peer-reviewed paper, or the docs of a well-run open-source project. Read the source before you cite it. If we differ from common practice on purpose, say why in one sentence.
- **Length:** one or two pages. A longer ADR usually holds design that belongs on a contributor page.

### Status

The status line holds one value:

| Status               | Meaning                                                                                   |
| -------------------- | ----------------------------------------------------------------------------------------- |
| `Proposed`           | The decision is under review in an open pull request.                                     |
| `Accepted`           | The decision is in force.                                                                 |
| `Superseded by NNNN` | A later ADR replaces this one. Read that ADR.                                             |
| `Deprecated`         | The decision no longer applies, and no ADR replaces it. The last update gives the reason. |

A rejected proposal is a closed pull request, not a status.
"Superseded in part" is not a status. A partial change is an `**Amended by:**` link in the header.
The header holds `**Status:**`, `**Date:**` and `**Authors:**`, then optional relation lines with links: `**Supersedes:**`, `**Amends:**`, `**Amended by:**`, `**Builds on:**` and `**Relates to:**`.

### Correct, update or supersede

An ADR records a decision. It is not a changelog. A bug fix after the fact goes in a changeset (`.changeset/*.md`).

| Change                                                                                                                         | What to do                                                                                                                                                                                                                                                       |
| ------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| A name, a path or a link is stale, or the prose breaks the [writing standard](../contributor/simplified-technical-english.mdx) | **Correct** it in place. Add no update block. Git history records the change. Do not change what was decided.                                                                                                                                                    |
| One rule or one consequence of the decision changed                                                                            | **Update.** Append `## Update — YYYY-MM-DD: <what changed>` with the reason. Never rewrite the text above it. If another ADR made the change, add it to `**Amended by:**`.                                                                                       |
| The Decision no longer holds as written, or the ADR would get its third update                                                 | **Supersede.** Write a new ADR that states what is true now. Cite each ADR that it replaces. List their rejected options under "Already priced and declined", with links. Set the status of each old ADR to `Superseded by NNNN`, and change nothing else in it. |
| A new ADR makes a part of another ADR wrong                                                                                    | **Cut** the wrong sentences there, with their updates and amendments, and link the new ADR. Do not add an amendment on top.                                                                                                                                      |
| The decision no longer applies, and nothing replaces it                                                                        | **Deprecate.** Set the status to `Deprecated` and append one update with the reason.                                                                                                                                                                             |

A new ADR can change an old decision.
It then says what changed and why, and it cites a source for the new reason.
Keep the reason for a rejected option if a contributor could propose it again.
If you remove a record, preserve its remaining rules and link to its last revision.

### Checks

`scripts/decisions-index.test.ts` runs in `vp run check`. It checks that:

- each ADR has a unique number and a heading with that number.
- each status is in the table above.
- each ADR link in a header points to an existing ADR.
- each Accepted ADR from 0081 has a `## Confirmation` section.
