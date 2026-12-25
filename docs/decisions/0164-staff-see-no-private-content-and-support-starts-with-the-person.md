# ADR 0164: Staff see no person's private content, and support starts with the person

**Status:** Superseded by [0197](0197-no-staff-route-returns-private-content-and-a-conversation-cannot-be-shared-with-an-admin.md)
**Date:** 2026-11-26
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decisions 2, 3, 7 and 9. [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md) decision 8.

**Amended by:** [ADR 0167](0167-a-project-has-one-reviews-workflow.md) (one Reviews workflow). The [amendment of 2026-12-05](#amendment-of-2026-12-05-a-private-disagreement-stays-private) (accepted, Felix 12-05 call) for decision 4. The [amendment of 2026-12-06](#amendment-of-2026-12-06-an-operator-is-not-a-default-reader) (accepted) for decision 8 and for elevation.

**Builds on:** [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md), [ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md)

## Context

[ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decided that no staff route can tell anything about one person.
Main still had four staff paths to a person's private content:

- **View as user.** An instance admin read a member's pages as that member, with a recorded reason.
- **The person-data export.** An instance admin downloaded a person's data, their conversation included.
- **Per-person results for admins.** A workspace owner could name the developer of every result for the workspace admins.
- **A disagreement.** The developer's explanation stayed readable to workspace admins with no end.

On 2026-11-26 the maintainer decided that staff do not see people's private content.
Operators must still run the server, find a failed turn and answer a data-subject request.
The real constraint is that an operator can find and fix a failure without reading what a person said.

## Decision drivers

- No staff route returns a person's words, Hephaestus's words to them, or their private results.
- An operator can still find one failed turn in the logs and metrics.
- A person can show their problem to support, and stop showing it.
- A data-subject request still gets its records, and its erasure.
- A deleted or erased message never survives in a copy.

## Considered options

1. **Keep the audited staff reads.** The audit row records a read after it happened. The person cannot stop the read, so it stays a monitoring path with a log.
2. **Remove every staff read and add nothing.** Support cannot debug a failed turn. Operators answer each access request by hand from the database.
3. **A support snapshot that copies the text** ([ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md) decision 8). The copy needs its own retention, erasure, workspace purge and definer function. A message that the person deletes survives in the copy until it expires.
4. **Remove the staff reads, keep content-free diagnostics and item-scoped acts, and let the person start a share that copies nothing (chosen).**

## Decision

Option 4.

1. **View as user is removed.** Its routes, headers, filter, rate limit, step-up hooks and pages go.
   - A request that still carries `X-User-View-Workspace` or `X-User-View-Account` is refused. An open tab of the old page cannot show an admin's own pages under another person's name.
   - Earlier `USER_VIEW` audit rows stay. They are the record of the reads that happened.
2. **An instance admin cannot download a person's data.** The preview and the erasure of a person-data request stay.
   - The admin delivers the frozen scope to the person's own data exports. Only the person downloads it, until the preview expires.
   - A download holds only the preview's records that the person's current scope still selects, read in one snapshot. A record that left the scope, such as a document that no longer names the person, is not in it. No unfrozen key joins it; a frozen row shows its current content.
   - Delivery needs the person's account. It refuses a scope with an identity that the account does not hold, because that identity can be another person's.
   - The delivery shipped in #5390.
3. **Per-person results for admins is removed.** The setting, its column and every person field and person filter of the staff review routes go.
   - Each workspace that had it on gets one configuration audit row.
   - The copy on the work still names its developer, as the work itself does ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 12).
4. **Item-scoped staff acts stay.** An approval works as ADR 0125 decision 3 says. A correction shows the explanation of a disagreement for 30 days after the person wrote it. After that, staff see only that a disagreement exists and when.
5. **Support starts with the person.** A person shares one of their own conversation turns with one active instance admin.
   - The preview shows exactly what the recipient reads: the turn's diagnostics, and its messages only if the person adds them.
   - The person confirms the digest of the previewed messages. A changed message refuses the share.
   - A share runs for 7 days. The person can revoke it at any time.
   - The person's list shows every active share and the 50 latest ended ones, each with its recipient, its state, its read count and its last read.
6. **A share copies nothing.** It stores ids, times and the digest.
   - A read renders the turn from its current rows. It shows the messages only while they match the digest. A deleted, erased or changed message is withheld.
   - The read counts in the statement that checks the recipient, the revocation and the expiry.
   - A read needs no recent sign-in. The person started the share, chose its one recipient and sees each read.
7. **Diagnostics hold no content.** A turn's diagnostics are its id, run id, surface, status, attempt, failure reason as a closed kind, failed model call and its provider status, and its times. With the run id, an operator finds the turn in the logs and metrics. No staff route lists a person's turns.
8. **One staff route returns a person's words:** the read of a support share, by its one recipient.

### What this changes in other ADRs

- [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 2: the audit rows of View as user stay.
- ADR 0125 decision 3: a correction starts with the person's flag (amendment of 2026-12-05).
- ADR 0125 decision 7: the delivery goes into the person's own data exports.
- ADR 0125 decision 9: the support snapshot is a share of one turn that copies no text.
- [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md) decision 8: `support_share_mark_read` is not needed, so the list has four definer functions. The share holds no person content, and its read counts with one update of the share.

## Consequences

- Good: no staff route returns a person's private content. A generated test sweeps every staff route.
- Good: a deleted or erased message disappears from every share with no extra step.
- Good: an operator debugs a shared turn from its run id, without its text.
- Bad: an admin sees a person's problem only after the person shares it.
- Bad: an answer can quote work that the recipient cannot read on the provider. The person sees the exact preview and can share the diagnostics only.
- Bad: a share of a turn that still runs can lose its text when the answer grows.
- Bad: a person without an account cannot get a delivery. The operator answers that request from the server's storage.
- Bad: the erasure preview still counts rows per store for one person. The operator needs the counts to confirm the scope of the request. The preview is audited and needs a recent sign-in.

## Confirmation

- `StaffRoutesReturnNoPrivateContentTest` fails when a staff route returns a type that a person's own conversation, Practice profile or support share routes return, or a `@PrivateContent` type. The support share read is its one exception. It also fails when a class named for View as user, Per-person results for admins or impersonation exists.
- `StepUpGateIntegrationTest.shouldRefuseARequestThatStillCarriesTheRemovedUserViewHeaders` fails when the old headers reach a page.
- `SupportShareIntegrationTest` fails when a share serves after its expiry or revocation, serves another recipient, shows changed or deleted text, or does not count a read.
- `EveryStoreErasureIntegrationTest` fails when an erasure leaves a support share of the person, as its sharer or its recipient.
- `PersonDataDeliveryIntegrationTest` fails when another account downloads a delivery, or when a download shows a row that the preview did not freeze or that the person's current scope no longer selects.
- `FeedbackReviewControllerIntegrationTest` and `PracticeReviewOutputControllerIntegrationTest` fail when a disagreement's explanation shows after 30 days.

## Revisit trigger

- Support needs more than one turn to understand a problem.
- The conversation tables get row-level security ([ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md)). The share read then needs a definer function.
- A works council or a data protection authority asks for a staff path, with a legal reason.

## Sources

- Regulation (EU) 2016/679, the [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj), Article 25(2). By default, personal data are not "made accessible without the individual's intervention". The share is that intervention.
- GDPR Article 15(3). The controller "shall provide a copy of the personal data undergoing processing". The delivery (#5390) gives the copy to the person and to nobody else.

## Update — 2026-11-28: What an instance admin can still export

This update changes no decision. It states how far decision 2 reaches.

Decision 2 removes the download of one person's data through a person-data request.
It does not remove these exports, which an instance admin can run:

| Export | What it holds about a person | Limit |
| --- | --- | --- |
| The security log, as CSV | For each event: the account and the acting account, with their names and email addresses, the IP address, the browser and the event details. An earlier user view also records the viewed account's ID | The newest 10,000 events that match the filters. The log keeps events for 12 months. |
| A research dataset | Pseudonymous practice history, with answers to feedback and usefulness ratings. No conversation and no free text | Only people whose current research consent permits it |
| A scan report, as SARIF, in a workspace that the admin opens | Problems in repository files. Their quotes from the work can contain names | A finished scan that is not a team scan and whose raw proof is still kept |

A research dataset is personal data. The code in place of a name does not make a person anonymous.
The privacy journal keeps the link between a code and an account after the dataset is closed, until its own retention removes it.

[Practice feedback language](../contributor/practice-feedback-language.mdx#tagline-and-lead) holds the rule for public copy.
[Privacy](../user/privacy.mdx#who-can-see-what) tells people what an instance admin can see and export.

## Amendment of 2026-12-05: a private disagreement stays private

**Status of this amendment:** Accepted (Felix, 12-05 call): D-1.

It replaces two clauses: the 30-day correction-text clause of ADR 0125 decision 3, and the matching clause of decision 4 here, with its confirmation. Everything else stays, including the person's support share.

- **A private disagreement is owner-only, its existence included.** Staff see neither its text nor that it exists. The original result is kept.
- **A flag goes to named readers.** When the person wants someone to act, they send a flag, such as **Something's wrong** ([ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md), amendment of 2026-12-06, item 5). Before the send, the person sees who will read it. A flag starts the correction of ADR 0125 decision 3.
- **A light Not helpful stays private.** Keep it apart from a flag only if people understand the difference.
- **The staff correction mark stays** as an item-scoped act (ADR 0125 decision 3). A staff member records their own reason. The mark never needed the person's private text.

**Dependencies, and the transition:**

- **Read side.** Staff routes stop returning a person's private disagreement, its text and its existence. `CorrectionWindow` and `ResultPresentation.disagreements` change with them.
- **Write side.** Today `FeedbackResponseService` rejects a blank Disagree explanation, and both web forms require it. Validation, `FeedbackResponseRequestDTO` and the forms change so the text is optional.
- **Contract text.** The descriptions of both DTOs change. The spec and the web and extension clients are then regenerated.
- **Tests and stories.** `PracticeReviewOutputControllerIntegrationTest` changes its day-29 assertion. The staff drawer story (`ResultLevel`) stops showing the disagreement.
- **Promises.** The user guide (privacy, Practice profile), the admin intended-purpose page, the contributor mentoring framework and the Practice profile's "Who can see this page" text change in the same pull request.
- **Existing disagreements.** The change narrows access, so it applies at once. No disagreement becomes visible to anyone new.

**Planned check.** Its implementing issue adds the test. None has run. A test fails when any staff route returns a private disagreement, its text or its existence.

## Amendment of 2026-12-06: an operator is not a default reader

**Status of this amendment:** Accepted (Felix, 12-05 call): W5.7 and W5.9.

- **Decision 8 keeps one staff route that returns a person's words:** the read of a support share by its one recipient.
  - A separate staff route into private content (ADR 0181, proposed) is deferred until a real unmet case exists.
  - No staff route returns a person's words, except the support share read. Team routes serve members, and an admin who is a member reads as a member ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), amendment of 2026-12-07).
- **Elevation.** An instance admin can enter a team workspace without membership.
  - The admin can then configure the workspace, repair its membership and read content-free diagnostics.
  - Elevation returns no Result, Problem, Feedback or quote about a person. This applies [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 1.
- **The support share stays for support.** It permits no model use, no research use and no reuse as an evaluation case. A person can choose an example and send it through it, with its readers shown.
- **No sharing prompt and no sharing workflow.** Hephaestus never asks a person to share, and never shares on its own. A person can show their own content directly.
- **Quality work stays inside existing access.** An authorized person searches the reviews and evidence that they may read ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md), amendment of 2026-12-06, item 6).
- **Staff reads of observations about a person's own work** follow ADR 0125, amendment of 2026-12-06, item 5.

## Update — 2026-12-06: the removal test goes with the upgrade floor

`PerPersonResultsRemovalMigrationTest` was removed with the upgrade floor of 1.0.0-rc.26.
It covered only the one-time conversion that recorded the removal. No other decision changes.

## Update — 2026-12-23: a migration test goes with the upgrade floor

`PerPersonResultsColumnDropMigrationTest` was removed with the upgrade floor of 1.0.0-rc.31.
It covered only the upgrade that dropped the column of the setting. No other decision or confirmation changes.
