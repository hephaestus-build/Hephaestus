# ADR 0140: Privacy facts go to a journal with a copy in object storage, and a database restore reapplies them

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Builds on:** [ADR 0091](0091-the-signed-helm-chart-is-the-only-supported-deployment-and-one-host-runs-it-on-k3s.md) (the chart and its backups), [ADR 0094](0094-a-provider-mirror-changes-only-on-a-definitive-answer-and-a-tombstone-is-not-an-erasure.md) (a tombstone is not an erasure), [ADR 0075](0075-a-transaction-is-one-use-case-and-talks-to-nothing.md) (one transaction for each use case)

**Relates to:**

- ADR 0149 (proposed in #4868, journal kinds of delivery experiments)
- ADR 0151 (proposed in #4862) decision 4 (outside effects after a restore)
- ADR 0141 (proposed in #4868, the research receipt)

## Context

A database restore goes back to a recovery point.
Every erasure and every revocation after that point is lost with the database.
Without a record outside the database, a restore brings back data that a person erased, and access that someone revoked.

Main handles erasures by hand.
An operator writes a recovery manifest (version 4) from log events, and the `erasure-recovery` profile reapplies it ([Erasure recovery](../admin/erasure-recovery.mdx)).
Step 9 of [Backup and restore](../admin/backup-restore.mdx) reapplies suspensions, session revocations and consent withdrawals by hand.

The conversation agent adds many new removals: Forget, deleted records, kept-out records, recalled transfers and research receipts.
A hand-written manifest cannot keep up.
The real constraint is that the record of a removal must outlive every backup that holds the removed data.

## Decision drivers

- A restore never brings back an erasure or a revocation.
- A replay of the record can only narrow access, never widen it.
- An instance without object storage keeps working, with a manual recovery that covers every kind of fact.
- A feature whose promise needs the journal runs only where the journal exists.
- No new service and no new database role.

## Considered options

1. **Keep the hand-written manifest.** The operator must find each new kind in the logs. A missed fact brings data back.
2. **A journal in the database only.** A restore loses the journal with the facts that it records.
3. **Journal every change,** settings and mutes included. The journal grows with every tap, and it records changes whose loss harms nobody.
4. **A hash chain or a signature on each fact.** Without an outside anchor, neither gives evidence of tampering. A forged fact can only remove data or end a grant.
5. **Hide newer rows after a restore with a seal.** Rows newer than the recovery point do not exist after a restore, so nothing needs a seal.
6. **A journal row, a copy in object storage, and a replay after a restore (chosen).**

## Decision

Option 6.

1. **A privacy fact is one `privacy_journal` row** in the transaction of its cause. It holds a kind and IDs, never content.
2. **The journal kinds are only removals and grant endings.** They are erasures, grant-ending revocations, account suspensions, session revocations, consent withdrawals and research receipts. The schema reference holds the one list.
   - Delivery experiments add `EXPERIMENT_WITHDRAWN` and `EXPERIMENT_KEY_DESTROYED`, as ADR 0149 (proposed in #4868) decides.
   - Settings, mutes, disagreements, corrections and additions are not journaled.
3. **A journal copy goes to object storage whenever a journal bucket is configured.**
   - One Helm value names the bucket, the prefix and the credential.
   - It defaults to the `privacy-journal/` prefix of the backup bucket when the chart's backups are on.
   - An operator who backs up the database another way configures a journal bucket. Examples are managed PostgreSQL and volume snapshots.
4. **Each fact is one small object, written before the person sees "done".**
   - The write uses `If-None-Match: *`, so a stored object is never replaced.
   - A conflicting retry reads the stored checksum. A match counts as stored. A mismatch raises an alert and keeps the acknowledgement waiting.
5. **A deny intent takes effect in the cause transaction.** This covers withdrawals, Forget, revocations and key destructions.
   - Person erasure puts the person's data on hold and queues the erasure. The worker waits for checksum confirmation before physical deletion.
   - Narrower removals can delete local data in the same transaction as the fact.
   - The requester's success reply and direct confirmation wait for the checksum. A feed frame can report the current local state, including a redaction.
   - While the copy is pending, the client gets `journal-pending`. The local restriction stays in effect.
   - Slack receives a transport acknowledgement after the local commit. The durable publication waits for the copy before it confirms the withdrawal to the person.
6. **The server gets one new credential.** It can write and read objects under the prefix only. It cannot list or delete. Bucket egress and trust of the bucket's private CA exist only when a journal bucket is configured.
7. **Journal objects outlive the oldest backup.** The admin guide recommends a separate journal bucket with Object Lock and a default retention. It warns that a default retention on the backup bucket blocks pgBackRest's expire.
8. **After a restore, the recovery reapplies the facts.**
   - The operator copies the prefix with the backup identity and mounts it.
   - Main's `erasure-recovery` profile reads the copy as manifest version 6: a header and facts in the shape of journal objects. It starts with background work off.
   - It reapplies every journaled fact before the server serves data. Then it replaces every feed epoch, so each client reads again.
   - If an object cannot be read, startup stops.
9. **The full guarantee needs a journal bucket.**
   - Only the copy in object storage makes every fact survive a restore without the operator's records.
   - So an instance with no journal bucket cannot start a delivery experiment or release a research dataset.
   - The commands that start an experiment and that release a dataset check it. They return `journal-bucket-required`.
   - Startup stops when a delivery experiment runs and no journal bucket is configured.
10. **With no journal bucket, the recovery is manual, and nothing waits.**
    - The operator writes manifest version 6 by hand from the restricted incident record, as on main.
    - Version 6 holds facts in the shape of journal objects.
    - So it can name every journal kind, Forget, experiment withdrawals and key destructions included.
    - Each journal row also writes one log event with its kind and IDs, never content. The operator cross-checks the manifest against these events.
    - The operator keeps these log events as long as the oldest backup.
    - The same hand-written manifest replaces a journal copy that is lost.
11. **Outside effects stay held until restore reconciles them,** as ADR 0151 (proposed in #4862) decision 4 decides.
12. **Other changes after the recovery point are lost.** Every person sees one notice in the app that names the recovery point.
13. **A research receipt journals what a later removal check needs.**
    - It holds the minimum disclosure metadata and the links from each subject to the released row keys.
    - It never holds the dataset bytes.

### What this changes in other ADRs

No ADR changes. The admin pages [Erasure recovery](../admin/erasure-recovery.mdx) and [Backup and restore](../admin/backup-restore.mdx) get these changes:

- manifest version 6 and its log events
- the journal bucket, and the features that need it
- the restore notice

## Consequences

- Good: with a journal bucket, a restore never brings back an erasure or a revocation, also on managed PostgreSQL.
- Good: with a journal bucket, the operator no longer writes the manifest by hand.
- Good: a forged or replayed object can only narrow access.
- Bad: the data goes on hold at once. A configured journal bucket can delay physical person erasure and the success reply.
- Bad: the server needs one more credential and, with a journal bucket, bucket egress.
- Bad: settings, mutes and disagreements after the recovery point are lost. Each person must repeat them.
- Bad: an instance without object storage cannot run delivery experiments or release research datasets.
- Bad: without a journal bucket, a restore is only as complete as the operator's manifest.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- JournalBeforeEffectTest fails when physical person erasure runs before its object is stored. It also fails when held data is read or used during a bucket outage.
- It also fails when a requester acknowledgement or a research byte leaves before its object is stored.
- JournalCoverageTest fails when a removal path writes no journal row or no log event.
- JournalCoverageTest also fails when a kind has no step in the recovery.
- A test fails when an experiment starts or a dataset is released with no journal bucket configured.
- `PrivacyRestoreDrill` restores a database snapshot. It fails when a later fact is not in effect again. It also fails when an invalid object does not stop startup, or a person does not see the notice once.

## Update — 2026-12-09: a restore records `restored_at` instead of replacing feed epochs

Decision 8 said that the recovery "replaces every feed epoch, so each client reads again".
Hephaestus has no feed and no epoch, and a universal feed is not planned.
The recovery now records `instance_settings.restored_at` and `restore_point` in the transaction that records the replayed facts, once for each recovery point.
Each client drops its cached data when it reads a `restored_at` that it has not seen.
A later feed uses `restored_at` as its epoch base.
Decision 12's notice is `GET` and `PUT /user/restore-notice`: `account.restore_notice_dismissed_at` holds the `restored_at` that the person dismissed, so a dismissal holds on every device and never hides a later restore.

## Update — 2026-12-23: an AI choice that permits less is a grant ending

A person's AI choice permits the use of AI for their work, so a choice that permits less ends a grant (decision 2).
It is the kind `AI_CHOICE_NARROWED`. A choice that permits more stays a setting that a restore loses (decision 12).
The recovery also withdraws every confirmation that the choice covers personal conversations, because the journal does not record when a person withdraws one.

## Update — 2026-12-24: a first In-house answer is a grant ending too

In-house now limits the reviews of a person's work in a team workspace, and a missing answer does not limit them ([ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#amendment-of-2026-12-24-in-house-limits-team-reviews)).
So a first answer of In-house permits less than no answer. It is a fact, and a recovery gives it to an account without an answer.

This is an exception to the rule that a replay only narrows access.
For work in a person's own scope, a missing answer allows no model, and the repeated answer allows an In-house model.
We accept that, because it is the answer that the person gave.
Personal conversations still wait until the person confirms the choice again.

## Update — 2026-12-24: a fact about a person names their identities

A backup can be older than the day on which a person linked an identity, or older than their account.
The restored database then holds that identity under an unclaimed account or under none, and a fact with only an account ID misses it.
So `ACCOUNT_SUSPENDED`, `AI_CHOICE_NARROWED` and `MEMBERSHIP_ENDED` also hold the exact identities of the account, in the form that `PERSON_ERASED` has.
These are provider user IDs, so decision 1 still holds. The log event does not carry them.

- A fact reaches the account that it names.
  It also reaches each account that holds one of its identities, if nobody ever claimed that account.
- A fact never reaches another claimed account. The recovery counts such an identity.
- For a block or a choice, an identity without an account gets an unclaimed one. An erased identity and a Figma login get none.
- A departure makes no account. The recovery counts an identity that no account holds.
- Each identity has the time of its link, also in `PERSON_ERASED`, because a restored GitLab can reuse a user number.
  A restored link that is later belongs to another person: the fact skips it, and an erasure stops.
  An account that the recovery makes keeps the recorded time, so the sign-in refuses a later holder as before.
- A link, except of a Figma login, records a standing choice again, with its first time.
  The join itself has no fact: that would not help a person whose account is newer than the backup.
- `SESSION_REVOKED` and `CONSENT_WITHDRAWN` need no identities, because an unclaimed account has no session and no consent.
  The server also refuses a session that the database does not hold.
- A membership end that the provider caused names no identity. The next member sync repeats it.

## Update — 2026-12-27: the restore has a table of its own, and Accounts orders the holds

The recovery records `restored_at` and `restore_point` in the table `database_restore` of Accounts, and no longer in `instance_settings`.
Accounts also orders what a restore holds, in one transaction before the server is ready: first the sends, then the changes at providers.
Delivery and Connections implement the interface `RestoreHold`. If a hold has no implementation, more than one, or fails, the recovery server does not start.

## Revisit trigger

- A restore drill finds a fact that the journal did not hold.
- Journal writes delay more than 1 % of erasure acknowledgements by more than 5 seconds.

## Sources

- Amazon S3, [Conditional writes](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html). `If-None-Match: *` refuses to replace a stored object. This gives decision 4.
- Amazon S3, [Object Lock](https://docs.aws.amazon.com/AmazonS3/latest/userguide/object-lock.html). Retention is a bucket or object setting, not a prefix setting. This gives the separate journal bucket of decision 7.

## Update — 2026-12-28: the journal keeps kinds with replay steps

The current journal has no writer or replay step for `EXPERIMENT_WITHDRAWN` or `EXPERIMENT_KEY_DESTROYED`.
The schema and the recovery manifest no longer accept these two kinds.

## Update — 2027-01-02: no kind for the Slack replies of an erasure

The journal no longer has the kind `SLACK_REPLIES_SETTLED`.
An erasure now erases its stores before it asks Slack to delete the replies.
A recovery therefore erases the stores and leaves the request erasing.
The server deletes the replies after the recovery, so the recovery needs no evidence that they are gone.

## Update — 2027-01-02: a restore signs everyone out

Each sign-out wrote a `SESSION_REVOKED` fact, so that a restore ended the same session again.
A restore now ends every session, token, MCP grant, unfinished sign-in and pairing of the backup, before the server starts.
That needs no fact, and it also covers a sign-out whose fact got lost.
Each person signs in again after a restore, and connects their MCP clients again.

For the same reason a restore removes every passkey and recovery code.
This locks nobody out: a passkey signs in only an account that also has a link to an enabled login provider.

The journal and the manifest no longer have the kinds `SESSION_REVOKED` and `CONNECTION_ALERTS_CHANGED`.
A lost change of connection alerts harms nobody, like the other settings of decision 2.
