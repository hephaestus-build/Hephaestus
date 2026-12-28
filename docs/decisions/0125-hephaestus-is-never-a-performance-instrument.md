# ADR 0125: Hephaestus is never a performance instrument

**Status:** Accepted
**Amended by:** the [ADR 0164 amendment of 2026-12-05](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md#amendment-of-2026-12-05-a-private-disagreement-stays-private) replaces decision 3's 30-day correction-text clause. The [amendment of 2026-12-06](#amendment-of-2026-12-06-ordinary-roles-validate-and-staff-reads-follow-decision-3) changes decision 3. The [ADR 0141 amendment of 2026-12-06](0141-research-datasets-build-on-the-research-module.md#amendment-of-2026-12-06-an-authorized-export-runs-without-a-default-second-approval) changes decision 13. All are accepted (Felix 12-05 call).
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md)

**Amends:** [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) rules 1, 19 and 21. [ADR 0047](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0047-the-practice-profile-has-one-reader.md), its View as user exception. [ADR 0051](0051-practices-across-the-workspace-counts-developers.md), its smallest count.

**Amended by:** [ADR 0153](0153-a-public-page-shows-instance-reach-released-once-each-half-year.md), [ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md), [ADR 0197](0197-no-staff-route-returns-private-content-and-a-conversation-cannot-be-shared-with-an-admin.md) (it supersedes ADR 0164, and support reads no content), [ADR 0167](0167-a-project-has-one-reviews-workflow.md) (one Reviews workflow)

**Builds on:** ADR 0124 (proposed in #4866)

**Relates to:** ADR 0141 and ADR 0149 (proposed in #4868), research datasets and delivery experiments. ADR 0139 (proposed in #4865), delivery decisions. [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) rule 16 incorporates the removal of the read-only admin view.

## Context

A person speaks honestly about their work only when what they say cannot reach their employer.
Hephaestus now keeps goals, lessons and a long conversation for each person.
An employer path to any of it would turn the product into a monitoring tool.

On main, three such paths exist.
An instance admin reads a member's Practice profile and conversation through **View as user** ([ADR 0088](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md) rule 16).
A workspace owner can turn on **Per-person results for admins**.
Workspace admins read every observation with its work item ([ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) rule 19).
[ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md) left one question open: whether admins should still see work items.

Under the EU AI Act, a system that evaluates the performance of workers is high-risk.
The person who approves Hephaestus for a team still needs to see that it works.
The real constraint is that no staff route can tell anything about one person.

Research on Hephaestus needs sequences of events for each person.
A researcher can also be course staff, and so the employer or teacher of the people whose data they study.

## Decision drivers

- No staff member can learn what one person said, received or did in Hephaestus.
- The approver sees that practices improve, without a view of people.
- Support can still help a person who asks for it.
- Text promises only what Hephaestus enforces. The operator can read its own servers.
- Research gets data for each person only by that person's consent, and never through a staff role.

## Considered options

1. **Keep the per-person views, with names hidden.** Names are inferable from the work item, the time and the team. A hidden name is a per-person view.
2. **No aggregate at all.** The approver sees no value and pushes for a person view.
3. **Usage dashboards.** They measure use of Hephaestus, which says nothing about practice and reads as monitoring.
4. **No per-person path, staff approvals and corrections on items only, and one monthly practice outcome for each practice (chosen).**

## Decision

Option 4.

1. **Staff get no per-person path.** Staff are instance admins, workspace admins and workspace owners. They get no conversation or feedback detail, no usage counts, no impersonation, and no person-level export or preview.
2. **View as user and Per-person results for admins are deleted.** Their routes, settings and audit rows go at the cutover.
3. **Staff see items only inside an approval or a correction.** Each such view shows exact fields and expires.
   - An approval under Approve first acts only while ADR 0122 (proposed in #4862) lets the copy stage and post. Its copy, item link and practice then stay readable for 14 days, as history that approves nothing.
   - A correction shows the observation and the person's explanation for 30 days.
   - No other staff view lists observations.
4. **No staff route returns an account ID beside an outcome.** A generated test sweeps every staff route.
5. **One monthly practice outcome for each practice.** Workspace admins see one value for each practice and month. An example is "verification steps present in 62 % of reviewed pull requests".
   - It counts only observations on the work.
   - It follows the disclosure rule of decision 14.
   - It never shows use of Hephaestus or any person.
6. **Practices across the workspace follows the disclosure rule of decision 14.** Its floor of 5 people replaces the 3 of ADR 0112. The following mechanisms of ADR 0112 stay. Decision 14 replaces its live and overlapping windows.
   - A split shows all its cells or only its total. The reader is not told why.
   - A typical range is read from at least 5 other developers.
   - `SmallCounts` on the server is the one home of the threshold.
7. **Exports.** The scan export covers only repositories that are public on the provider. The admin export of a person's data becomes a sealed delivery to that person.
8. **Personal data reaches the person by self-service.** The person uses the data access export and the portable download ([ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md)).
9. **Support sees content only through a support snapshot.** The person shares one snapshot with a named recipient and can revoke it. The snapshot shows its last read and its read count.
10. **The operator statement.** Settings show **Who runs this server**, with the operator's name and a link to its statement.
    - The first screen promises only what Hephaestus enforces: "Acme's admins and managers cannot see this in Hephaestus."
    - "Your employer sees nothing about you" appears only where the operator declares that it is not the employer.
11. **Activity shows each reader only what that reader may read.** Its sort stays as ADR 0093 decides it.
    - A member-visible Activity projection follows the provider reader rules of [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md). Or it shows only sources that every member may read. So ADR 0093 rule 1 changes.
      Member Activity shows a repository only when the server can confirm that every member may read it.
      A repository counts while the provider recently confirmed it public.
      It also counts while the last listing of its readers completed within the visibility bound.
      That listing must give the provider link of each current member a role that reads code.
      On GitLab, Guest does not read code.
      Open work shows no counts of people, so it follows the signed-in reader alone, with the same proof.
    - No member-visible projection shows conversations, personal records or practice feedback.
    - The owner's item cards live on a separate owner-only route with its own cache (ADR 0150, proposed in #4862).
12. **The copy on the work names its developer,** as the work itself does. The admin guide tells the operator that this copy is public to the employer.
13. **Research is the one carve-out.** Sequences for each person exist only in research datasets of people who allowed research use.
    - Who may receive a dataset, and when it needs the floor of 20: ADR 0141 (proposed in #4868).
    - Who runs a delivery experiment and who holds its stop switch: ADR 0149 (proposed in #4868).
    - No staff role and no product surface sees the sequences or the delivery decisions.
14. **One disclosure rule covers every figure that staff, the steward or a research recipient sees.** The server enforces it before any figure or dataset leaves.
    - Each cell counts at least 5 people. `SmallCounts` holds that floor.
    - A unanimous cell, in which every person has the same outcome, is suppressed.
    - Figures are released only for fixed, non-overlapping calendar periods. A period's figure is released once and never recomputed.
    - A correction can only suppress a released figure. For comparable figures in one period, use one fixed partition of contributors across all routes and refuse overlapping cuts.
    - Linkable fields, such as exact timings and version sequences, are suppressed or coarsened.
    - Text that quotes a private message or names a bystander is omitted.
    - Sorting by a value that the floor withholds must not reveal it, so withheld cells sort as one group.
    - ADR 0141 (proposed in #4868) applies this rule to research datasets and owns their floor of 20.

### What this changes in other ADRs

- [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md) is superseded. Decision 6 keeps its mechanism and raises the threshold. Its open question gets the answer of decision 3: admins see work items only inside an approval or a correction.
- [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) rule 1 changes. Member-visible Activity no longer reads repositories that a member cannot read on the provider (decision 11).
- ADR 0093 rule 19 changes. Admins no longer read the observations of the review and delivery pages, except inside an approval or a correction. Rule 21 goes, because no read-only user view exists.
- [ADR 0088](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md) rule 16 keeps "Nobody acts as another account". The read-only user views go.
- ADR 0131 (proposed in #4862) supersedes ADR 0082. It keeps the conversation for its owner only, without View as user.
- [ADR 0047](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0047-the-practice-profile-has-one-reader.md) loses its View as user exception. The Practice profile has one reader with no exception.

## Consequences

- Good: no staff route can tell anything about one person. A test proves it for every route.
- Good: the approver sees a practice improve over months.
- Good: support still works, by the person's own act.
- Bad: an instance admin cannot debug a person's problem from that person's pages. The person must share a snapshot.
- Bad: workspace admins lose the observation lists that they use to find wrong results. They see a result only when a person asks for a correction.
- Bad: with 5 in place of 3, Practices across the workspace shows more total-only splits. A workspace of 30 to 40 developers sees this often. ADR 0112 priced this cost and declined it. We now accept it, because the page is part of the promise that no one learns about one person.
- Bad: teams of fewer than 5 people see no monthly practice outcome. The page says why.
- Bad: a unanimous figure shows no value, even when the news is good. A practice that every developer meets shows no monthly practice outcome.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- A generated staff route test fails when a staff route returns an account ID beside an outcome.
- `SmallCountsTest` fails when a count of 1 to 4 people shows, or a split with such a cell shows a cell.
- A disclosure test fails when a figure from fewer than 5 people or a unanimous cell leaves the server. It also fails when a period's figure is recomputed or released twice, or when two released periods overlap. The fixture publishes two disjoint cohorts. It refuses a third figure over both cohorts plus one person in the same period.
  It refuses it even when every proposed figure passes the floor.
- A route test fails when any route reads another account's conversation, records or Practice profile.
- An Activity route test fails when a member sees work from a repository that the member cannot read. It also fails when a member sees another person's item cards.
- `ArchitectureTest` fails when a class named for View as user or Per-person results for admins exists.

## Revisit trigger

- A works council or a data protection authority asks for a staff path that this ADR forbids. It gives a legal reason.
- Workspaces of 30 to 40 developers report that Practices across the workspace is empty most of the time.
- Approvers drop Hephaestus because the monthly practice outcome does not show its value.

## Sources

- Regulation (EU) 2024/1689, the [AI Act](https://eur-lex.europa.eu/eli/reg/2024/1689/oj), Annex III point 4(b). AI systems "to monitor and evaluate the performance and behaviour of persons" in work relationships are high-risk. Hephaestus has no per-person staff path, so it stays outside that use.
- Microsoft, [Viva Insights privacy settings](https://learn.microsoft.com/en-us/viva/insights/advanced/setup-maint/privacy-settings). The minimum group size is "the minimum aggregation threshold for insights", and it must be "at least five". This sets the threshold of decision 6.

## Already priced and declined

- [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md#considered-options) option 1: no threshold. Still declined.
- [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md#considered-options) option 2: a threshold of 5. ADR 0112 declined it because it hides most splits. This ADR now chooses it, for the reason in Consequences.
- [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md#considered-options) option 3: hiding cells until the hidden cells hold enough people. Still declined. It closes the subtraction but not the inference. Decision 6 keeps "all cells or only the total".
- [ADR 0112](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0112-practices-across-the-workspace-hides-counts-of-fewer-than-3.md#considered-options) option 5: noise or rounding. Still declined.
- [ADR 0051](0051-practices-across-the-workspace-counts-developers.md#considered-options): a smallest count of 10. Still declined. Every staff-visible aggregate uses 5, the monthly practice outcome included. One floor gives one answer for a workspace of six.

## Update — 2026-11-24: decision 14 covers a public page

[ADR 0153](0153-a-public-page-shows-instance-reach-released-once-each-half-year.md) extends decision 14 to the public page **Hephaestus in numbers**.
The page shows only instance totals of reach, in fixed half-years, with floors, rounding and a dominance rule.
Its rules hold for every reader, signed in or not.

One exception applies to the page. The floor of 5 people applies to each period before any figure can appear, not to each figure. Only one figure counts people.
Staff can read the page like anyone else. Decision 1 still holds: a staff role gives no usage counts beyond this page.
Option 3 stays declined: the page shows no use of Hephaestus by a person or a workspace.

## Amendment of 2026-12-06: ordinary roles validate, and staff reads follow decision 3

**Status of this amendment:** Accepted (Felix, 12-05 call): W3.4 and the target permissions for staff reads.

This amendment changes decision 3 for validation and states the target permissions for staff reads.
[ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md) governs private disagreement.

1. **Members and workspace admins stay the ordinary roles.** There is no reviewer roster and no required human-mentor role. Peers, coaches and leads already mentor informally.
2. **Anyone with team access can inspect, disagree or flag,** as the reader rules of each record permit.
3. **Validation.** A practice can require formal validation of a Result or an observation. A workspace admin then validates it ([ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md), amendment of 2026-12-06).
   - The admin validates only an item that they can already read. Admin status adds no route to private material.
   - The validation view shows the finding and its evidence. It never shows private feedback text or a conversation.
   - A validation records the exact target, the admin, the time and the reason. Check current access and evidence each time the decision is used.
   - Item correction stays independent of validation.
   - **A `TEAM` review.** A workspace admin who is a current member of that team validates it. This can be a coach who belongs to the team.
     An admin outside the team has no validation path. To validate, the admin joins the team. Its members then see the admin as a member ([ADR 0167](0167-a-project-has-one-reviews-workflow.md#amendment-of-2026-12-07-only-current-team-members-read-team-reviews), amendment of 2026-12-07).
     If the team has no such member, the review stays unvalidated and says so. Nobody gets another read for validation.
     This rule is a coordinator decision of 2026-12-07, within Felix's decision of 2026-12-07 on team readers.
4. **Attribution.** Each output says whether AI or a person wrote or checked it. When a person checked AI feedback, the output shows both.
5. **Staff reads of observations about a person's own work (`PERSONAL` audience).** Decision 3 is the target permission.
   - A staff route returns such an observation only inside a validation that its practice requires.
   - It also returns one inside a correction that the person started with a flag.
   - Team observations reach only the team's members. An admin outside the team reads none ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), amendment of 2026-12-07). Operational reviews, such as scans and trials, do not change.
   - This replaces the **Approve first** bullet of decision 3 and its 14-day history.
   - Current code does not yet match this rule in every staff read. The cutover closes the difference, and the user-facing privacy text says the same as this rule.
     The staff routes of results, problems, feedback and item traces need an admin or owner membership.
     Thus elevation does not read them through these routes ([ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md#amendment-of-2026-12-06-an-operator-is-not-a-default-reader), amendment of 2026-12-06).
6. **Quality investigation stays inside existing access.** An authorized person searches across the reviews and evidence that they may read. Nobody gets a new read of private content for it.

## Update — 2026-12-12: practice review figures

Decision 14 applies the floor per overview or timing response, so readers can compare overlapping windows or read a window twice.
The [December 7 amendment to ADR 0167](0167-a-project-has-one-reviews-workflow.md#amendment-of-2026-12-07-only-current-team-members-read-team-reviews), implemented in [#6245](https://github.com/hephaestus-build/Hephaestus/pull/6245), limits an administrator outside the team to setup and operational status.
The [review list](https://github.com/hephaestus-build/Hephaestus/blob/main/server/application/src/main/java/de/tum/cit/aet/hephaestus/reviews/review/dto/ReviewContentState.java) gives the status and UTC days of each hidden review, so the reader can already count runs by status and day.
The [review access rule for figures](0167-a-project-has-one-reviews-workflow.md#update--2026-12-12-practice-review-figures) defines which reviews can contribute.
We declined whole bucket periods with totals withheld when any bucket is withheld, and adopting them needs a new decision.

The outcomes of personal reviews no longer count in these figures ([ADR 0167](0167-a-project-has-one-reviews-workflow.md#update--2026-12-22-personal-observations-leave-the-practice-review-figures), update of 2026-12-22).

On 2026-12-28, decision 14 stops applying the floor to workspace admins’ review, result, and mark counts on the workspace **Overview** and the **Reviews** report because those admins can read the same fields in **All reviews** and **Results**.
