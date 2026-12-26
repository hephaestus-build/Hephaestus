# ADR 0197: No staff route returns a person's private content, and a conversation cannot be shared with an admin

**Status:** Accepted
**Date:** 2026-12-24
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md)

**Amends:** [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decisions 2, 3, 7 and 9. [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md) decision 8.

**Amended by:** The [amendment of 2026-12-24](#amendment-of-2026-12-24-a-person-data-request-shows-no-numbers) for decision 3.

**Builds on:** [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md)

## Context

[ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md) removed the staff reads of a person's private content: View as user, the person-data download by an admin, and the names in results.
It added one staff read: a person could share one turn of their conversation with one instance admin for 7 days.
That share needed three controllers, a dialog, an admin page, a section in User settings and an exception in the rule for staff routes.

The real constraint is the promise to the person: what they write to Hephaestus stays between them and Hephaestus.
Each exception makes that promise harder to state and to check.
A person can describe a problem without a staff route into their conversation.

## Decision drivers

- One rule for staff routes, with no exception that a person must know.
- A data-subject request still gets its records, and its erasure.
- A stored share is personal data. Its export, erasure and age limit stay.
- No new reader of any stored record.

## Considered options

1. **Keep the share.** It stays the one staff route that returns a person's words, with its own page, settings and rules.
2. **Remove the share and delete the stored rows at the upgrade.** A person then loses the record of who read their shares before its age limit.
3. **Remove the share, and keep the stored rows until their age limit (chosen).** Nobody can open them. The table, its export, its erasure and its retention job stay.

### Already priced and declined

[ADR 0164](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0164-staff-see-no-private-content-and-support-starts-with-the-person.md#considered-options) rejected audited staff reads and a support snapshot that copies the text. Both stay rejected.
It also rejected the removal of every staff read with nothing in its place, because support then cannot debug a failed turn.
This ADR accepts that cost for the route. An operator still reads the state and the failure of a turn in the database, as [Metrics](../admin/metrics.mdx) describes.

## Decision

Option 3.

1. **No staff route returns a person's words, Hephaestus's words to them, or their private results.** No staff route lists a person's turns. A team's space is not private content: [ADR 0167](0167-a-project-has-one-reviews-workflow.md) decides who reads it.
2. **View as user stays removed.**
   - A request that carries `X-User-View-Workspace` or `X-User-View-Account` is refused.
   - Earlier `USER_VIEW` audit rows stay. They are the record of the reads that happened.
3. **An instance admin cannot download a person's data.** The preview and the erasure of a person-data request stay.
   - The admin delivers the frozen scope to the person's own data exports. Only the person downloads it, until the preview expires.
   - A download holds only the preview's records that the person's current scope still selects, read in one snapshot. No unfrozen key joins it. A frozen row shows its current content.
   - Delivery needs the person's account. It refuses a scope with an identity that the account does not hold.
   - The export of the security log, a research dataset and a scan report stay. [Instance administration](../admin/instance-admin.mdx) says what they hold about people.
4. **Staff review routes have no person field and no person filter.** The copy on the work still names its developer, as the work itself does ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 12).
5. **Item-scoped staff acts stay.** An approval works as ADR 0125 decision 3 says. A staff member can mark a result as wrong and record their own reason.
6. **A private disagreement is owner-only, its existence included.** Staff see neither its text nor that it exists. A **Not helpful** answer and the other ratings stay private too. When a person wants someone to act, they send a flag, and see before the send who will read it.
7. **A conversation cannot be shared with an admin.**
   - The routes, the pages, the settings section and the action on a message are removed.
   - No route opens a stored share, for the person or for the recipient.
   - The table `support_share` stays, and no code adds a row. An hourly job deletes a share 90 days after it ended.
   - A person-data delivery shows the person their own shares, with the read count and the last read. A share addressed to them shows only its id and times.
   - The erasure of a person deletes their shares and the shares addressed to them.
8. **Elevation gives configuration, membership repair and diagnostics that hold no content.** It returns no Result, Problem, Feedback or quote about a person ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 1).
9. **Quality work stays inside existing access.** An authorized person searches the reviews and evidence that they may read. A separate staff route into private content (ADR 0181, proposed) stays deferred until a real unmet case exists.

### What this changes in other ADRs

- [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) decision 9: there is no support snapshot. Its other decisions stay as ADR 0164 amended them.
- [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md): a support recipient is no longer a kind of reader. Decision 8 has four definer functions, without `support_share_mark_read`.
- [ADR 0071](0071-every-user-visible-failure-is-observable.md), amendment of 2026-12-06, item 4: a quality case has no shared conversation to read. Use a synthetic example.
- [ADR 0142](0142-a-maintainer-signs-a-manual-release-check-and-an-offline-simulation-checks-contact.md) decision 4 stays a design. Its share with the maintainers does not exist, and it can no longer build on the support share.

## Consequences

- Good: the rule for staff routes has no exception.
- Good: the promise to the person is one sentence.
- Bad: an instance admin cannot see the state, the run ID or the failure reason of one turn. The admin searches the logs and metrics by time.
- Bad: a person who wants help must describe or copy the exchange themselves.
- Bad: the person's record of who read a share is no longer in User settings. They ask for it with an access request.
- Bad: a person without an account cannot get a delivery. The operator answers that request from the server's storage.

## Confirmation

- `StaffRoutesReturnNoPrivateContentTest` fails when a staff route returns a type that a person's own conversation, Practice profile or personal goal routes return. It also fails when a class named for View as user, Per-person results for admins or impersonation exists.
- `StaffRoutesReturnNoPrivateContentTest` and `FeedbackAnswerPrivacyArchTest` fail when a staff response holds a person's rating of feedback.
- `StepUpGateIntegrationTest` fails when the old View as user headers reach a page.
- `PersonDataDeliveryIntegrationTest` fails when another account downloads a delivery, or when a download shows a row that the preview did not freeze or that the person's current scope no longer selects.
- `PersonDataDeliveryIntegrationTest` also fails when the answer to the admin differs between a store with rows and an empty store, or holds more of a store than its name and state. It fails too when an unknown identity reads as found data or gets a login, and when a completed request, the audit entry or the log holds the name or the login.
- `SupportSharePersonErasureIntegrationTest` fails when an erasure leaves a stored share of the person, as its sharer or its recipient.
- `SupportShareRetentionSweeperIntegrationTest` fails when a share stays past its age limit, or goes before it.
- `WorkspacePurgeIntegrationTest` fails when the purge of a workspace deletes a stored share before its age limit.

No test refuses a new way to share a conversation. Review of the pull request that adds one catches it.

## Revisit trigger

- Instance admins report more than once a month that they could not solve a person's problem without the exchange.
- A works council or a data protection authority asks for a staff path, with a legal reason.

## Sources

- Regulation (EU) 2016/679, the [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj), Article 5(1)(c). Personal data are "adequate, relevant and limited to what is necessary". This gives decision 7: support does not need a standing path into a conversation.
- GDPR Article 15(3). The controller "shall provide a copy of the personal data undergoing processing". This gives decision 3 and the export of a stored share.

## Amendment of 2026-12-24: a person-data request shows no numbers

It changes decision 3 (#4988). Before it, the preview and the erasure showed the number of rows in each store for one person.

- **An admin sees each store by its name and its state.** The state is not done, done or not confirmed. Done says that the step of the erasure ran: some stores keep a limited record by design. The answer gives no number of rows, and it does not say that a store is empty.
- **Reason.** The admin confirms the scope of a request with its resolved identities and needs no numbers. Numbers of conversations, messages and results show how a person uses Hephaestus.
- **The page now shows the name and the login of the person, so that an admin can check the ID.** An ID with a typing error can belong to another person. The page shows them only for the person of the request, in no list and no search. If Hephaestus knows none, the page says so.
- **The name and the login are read for each answer, and no log keeps them.** The request itself keeps the person's GitHub or GitLab logins, display names and names on linked commits, because the erasure searches stored texts for them. It keeps them from the preview until it completes or expires. A completed or expired request holds none. The [personal data map](../admin/dsms/personal-data-map.mdx) describes them.
- **The answer says whether the request found any data at all.** An identity with a typing error finds none, and the admin must see that before the reply to the person. The signal covers the whole request and names no store.
- **The request still stores the numbers.** A Resume adds the rows of each pass to the receipt, and the server reads from the preview's numbers only the list of stores and whether there is data. No page shows them. An admin's own records for an access request list the receipts that name the admin, without the numbers.
- **Limit.** The request still lists the copies outside Hephaestus that an erasure must remove, and says when it waits for Slack. The admin needs both to finish the erasure.
