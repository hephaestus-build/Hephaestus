# ADR 0161: A verified Slack DM can use personal context with a grant

**Status:** Proposed
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md) decisions 4–5 and the DM fallback.
**Amended by:** [ADR 0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md) (a plan has no checkpoints, so that part of decision 4 falls away). The [amendment of 2026-12-09](#amendment-of-2026-12-09-one-toggle) (accepted, a coordinator decision): the grant is one toggle.

**Builds on:** [ADR 0158](0158-the-mentor-orders-commitments-per-person-and-answers-per-request.md), [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).

## Context

People ask the same mentor for help in the app and Slack. The channels keep separate histories. Slack controls retention, and workspace or organization owners can obtain export access to direct messages on eligible plans. The person needs to know when personal context can shape a Slack reply. [Slack export options](https://slack.com/help/articles/201658943-Export-your-workspace-data).

## Considered options

- **One detail level for every reply.** The former Notice and Full levels couple model access to the amount of text sent. A general level cannot distinguish a work answer, a private read, and a private disclosure.
- **Keep Slack on work context only.** The default route stays useful, but a person outside the app cannot opt in to continuity on their personal goals.
- **Use the default work context and offer an explicit grant.** Keep permission to read an item separate from permission to publish. Verify both during delivery.

Already priced and declined are mirrored conversations and bidirectional sync. [ADR 0123](0123-slack-is-a-channel-into-the-one-conversation.md#considered-options).

## Decision

The coordinator accepted decisions 1 and 2 on 2026-12-16.
The [one-toggle amendment](#amendment-of-2026-12-09-one-toggle) remains accepted.
Decisions 3–7 remain Proposed except for the changes in that amendment.

On 2026-12-16, the coordinator added the workspace's practice catalog and name to the closed list in decision 2.
Slack turns use only part of that list today.
They omit posted feedback, the person's language and the preferred answer length.

1. Keep one mentor relationship and separate places. A Slack ask belongs to its verified team, channel and optional native thread root. Fix that route at intake. Verify the reader set, including applicable export readers. A requested answer stays in the original place unless the person explicitly chooses a permitted handoff. App entries and legacy mixed transcripts stay in the app. Edits and deletes update the exact source message and its basis.
2. Reply to an explicit question with the default closed list. The provider can use the ask, eligible history from the exact place, the person's language and answer length, and feedback already posted on work that all the destination's readers may read. A fixed **Open in app** pointer can accompany a useful answer or help when the allowed sources are insufficient. Its text, presence and timing depend on the ask and allowed state. Opening it authenticates the person and checks access again.
3. Confirm delivery of the fixed retention and export notice before the first substantive reply for a person and binding. The notice links to that binding's app settings. Ordinary replies require no grant or acknowledgement action. Retire Notice and Full. A past Full setting, a Slack message, a link and a reaction grant nothing. Keep proactive contact under its own policy.
4. Only the account owner can opt in. Record the grant and acknowledgement of the retention and export terms in the app, for that account and binding. It can cover the person's confirmed goals and agreements, typed prior decisions, eligible recent request status and results, and answer preferences. Each item keeps its original custody. App transcripts and summaries, raw private work text, unposted or withheld assessments, another owner's items and another workspace's records stay outside the grant. *Changed on 2026-11-30 (ADR 0168 decision 27):* the grant can also cover the active plan checkpoints of the person's own `PERSON` or `SOLO_PROJECT` plan assignment. Decision 5 checks each checkpoint as it checks any other item. A `TEAM_PROJECT` checkpoint never enters a DM. *Changed on 2026-12-24 (ADR 0196):* a plan has no checkpoints, so this part falls away.
5. Check every additional item before model use. Require the active owner grant at its current generation, custody permission for this binding, an assignment and payer permitted for personal-purpose inputs, and a verified one-to-one DM with acknowledged terms. Exclude a failing item before the model call. Store each admitted source revision and grant generation in the basis. Repeat the checks at result commit, render and send. If an item used by the model fails any check, discard the entire grant-dependent draft. Revocation advances the held grant generation in the same transaction. Derived replay and summaries lose that authority as well. On recovery, invalidate restored grants before the server opens access. The person can opt in again in the app.
6. Publish only allowed conclusions and next steps. Check the full proposed reply against the private admitted refs before render and send. Refuse raw private spans and withheld content. Fall back to an independently built default answer or a fixed app pointer. Count a possible earlier write as unconfirmed until readback resolves it. Use one terminal result and one stable delivery key. Revocation stops future use and writes. Copies already held by Slack follow its retention and export rules.
7. A shared channel never receives a personal grant. A shared answer needs its own capability and whole-audience proof. Keep shared channels disabled until the configured audience passes the release proof. Keep app cards and approval actions in the app.

## Consequences

The mentor can answer a goal-related question in a DM the person chose. Export readers may see the authorized conclusion in a posted answer. A person can revoke future use from the app. The app has to show a clear reason when more context is unavailable. Both default and granted answers need a delivery receipt or an explicit unconfirmed state.

## Confirmation

**Decision 1.** These tests cover separate app and Slack histories, edits and deletions.

- `SlackTurnReadsNoAppEntryIntegrationTest` checks the Slack prompt, entries, situation, documents and search results for app content.
- `ConversationContextPathBuilderIntegrationTest#shouldStartAnAppTurnFromTheAppSummaryAndNotFromASlackOne` checks that an app turn uses the app summary.
- `ConversationContextPathBuilderIntegrationTest#shouldStartASlackTurnFromTheSlackSummaryAndLeaveEveryAppEntryOut` checks that a Slack turn uses the Slack summary and excludes app entries.
- `ConversationEntryServiceIntegrationTest#shouldKeepNoCopyOfTheEarlierWordsWhenTheDeveloperEditsASlackMessageAfterItsTurnRan` checks that an edit replaces the old words in the stored message.
- `SlackEventMessageHandlerTest#shouldRouteADeletionOfTheDevelopersDmWhenSlackReportsMessageDeleted` checks that the deletion identifies the original Slack message.

The 1.0 release walk-through checks the route fixed at intake and the reader set, including export readers.

**Decision 2.** These tests cover what the turn can read.

- `SlackTurnDocumentsIntegrationTest` checks the whole model input, the exact files, fresh sandbox, refused loads, links and feedback claims, and revocation. It also checks that app turns keep full access.
- `WorkspaceContextBuilderTest#shouldDenyUnlistedSourcesWithOrWithoutAGrant` checks both the archive and detail reads.
- `SlackTurnGrantAdapterTest` checks a different account, a missing active link and a connection to another team. `SlackSeamDefaultsConfigurationTest` checks the default when Slack is disabled.
- `TurnContextLoadsTest#shouldNotAskLoadersForARestrictedIndex` checks that loaders supply no index entries.
- `turn.spec.ts` checks that the model can read the catalog and list the folder with `bash` without `load_context`. `kubernetes-chart-render-sandboxes.test.ts` checks the exact mounts of the conversation template.

The 1.0 release walk-through checks these cases before the grant is enabled.

- A granted DM uses the approved goal and a prior decision. The answer gives a useful conclusion without copying raw text. A candidate that copies a private span uses the default answer.
- The same ask without a grant gives a useful answer and the fixed app pointer. The personal canary is absent from all DM surfaces, including the provider request and replay.
- Revocation during the attempt fences the old generation at result commit, render and write. An assignment that loses personal-purpose eligibility invalidates the entire draft that used it. A retry uses the same route and retains any earlier ambiguous delivery. A restored grant cannot revive the old draft.
- A second binding, another workspace, an unacknowledged notice or an ineligible assignment cannot admit the private item.
- A channel reply uses project inputs only. A guest or stale audience gets a hold.
- A slow task runs with a scoped read-only token and no delivery credential. The server checks its result again before commit and delivery.

## Amendment of 2026-12-09: one toggle

**Status of this amendment:** Accepted, a coordinator decision of 2026-12-09 under Felix's instruction of 2026-12-09 to cut privacy machinery that is more cautious than the law and the product need. Felix has not accepted the text himself.

- **Decision 4.** The grant is one toggle in the app: "Use my goals in Slack direct messages". The app shows it with the Slack retention and export notice. To turn it on is the acknowledgement.
- **Decisions 3, 5 and 6.** These requirements are removed:
  - the acknowledgement of a notice for each binding before the first reply;
  - the check of the full proposed reply against private admitted refs;
  - the independently built default answer;
  - the discard of the entire granted draft.
- The composer is told not to quote private records. The existing checks of each item before model use stay.
- **Decision 7.** A shared channel answers with project inputs only, to the current members of the channel. A channel with a guest or an external organization gets no answer. No separate release proof applies.
- **§ Confirmation.** These checks no longer apply:
  - a candidate that copies a private span uses the default answer;
  - an assignment that loses its eligibility invalidates the entire draft;
  - an unacknowledged notice cannot admit the private item.

  A guest or stale audience gets no answer instead of a hold. The other checks stay.

**Confirmation of this amendment:** tests before release.

- With the toggle off, a DM answer uses no personal context. With it on, the answer can use the person's goals.
- Turning the toggle off stops the use of personal context from the next answer on.
- A shared channel with a guest or an external organization gets no answer.

## Revisit trigger

Review the permitted item list when people repeatedly use the app pointer for the same kind of private record. Review the publication check if it rejects an approved next step or permits a raw span.

## Sources

- [Slack export options](https://slack.com/help/articles/201658943-Export-your-workspace-data) identifies when a Slack DM can enter an organization export.
- [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) defines one delivery key and readback for unknown outcomes.
