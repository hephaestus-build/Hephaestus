# ADR 0168: A mentoring plan is an optional intent with immutable versions that an admin publishes and assigns explicitly

**Status:** Superseded by [0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md)
**Date:** 2026-11-29
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (the COMMITMENTS section gains the active checkpoint, decision 27), [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md) decision 4 (the DM grant can cover the person's active plan checkpoints)

**Builds on:** [ADR 0028](0028-source-synced-practice-catalog.md) (catalog layers), [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) (tenancy), [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) (one account, linked identities), [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (one model, files as a serialization), [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md), [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md), [ADR 0128](0128-a-derived-record-keeps-its-basis-and-revocation-travels-by-generation.md) (basis and staleness), [ADR 0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md), [ADR 0148](0148-actions-need-an-approval-bound-to-a-digest-and-1-0-reserves-only-their-names.md) (approval bound to a digest), [ADR 0164](0164-staff-see-no-private-content-and-support-starts-with-the-person.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), [ADR 0167](0167-a-project-has-one-reviews-workflow.md) (`requestKey`, `project_team_repository`, audience reads)

**Relates to:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md), [ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) (a checkpoint is not a check-in), [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) (a goal is the person's own record), [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md), [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md), [ADR 0169](0169-an-mcp-client-drafts-a-mentoring-plan-under-its-own-scopes-and-only-the-browser-publishes-it.md) (the MCP and rehearsal boundary)

## Context

A course or a project often has an intent: what people should do, when, what counts as evidence, and who confirms it.
Hephaestus has no place for that intent.
The source-only mode works today: a brief, the work, and the practice criteria. It stays valid.

The first case is an introductory solo course.
About 50 learners each work in their own GitLab project under a course group.
Each of days 1 to 4 has work that should be ready that day, and a tutor confirms it on the next workday.
A learner keeps working on the next day while the tutor has not confirmed yet.
Day 9 is a fixed presentation date for everyone.
The instructor wants one plan for all 50 projects, set up in the web app in one sitting.

A second case has no course: a handover note for a named person, with no dates.

The real constraint: a plan is configuration that names people and their work.
It must not become a second permission set, a workflow engine, a grade, or a staff view of one person.
It must never rewrite evidence or a decision that a person made under an earlier version.
It is a durable domain object, not a trial shape.

## Decision drivers

- **Optional.** No review, no feedback and no mentor turn needs a plan.
- **One model and one path for each fact** (ADR 0110, ADR 0118). The web app, MCP, import and export use the same handlers and the same validator.
- **The web app is complete on its own.** Every step works without MCP and without a file.
- **Published means immutable.** A change is a new plan version.
- **Nothing moves by itself.** Only an explicit act moves a scope to another plan version.
- **The person approves the exact effect** (ADR 0148).
- **Code controls access, timing and effects. The model never records a fact. People own decisions.**
- **Editing a plan and being in its audience are separate authorities.**
- **Staff see no person's state** (ADR 0125, ADR 0164).
- **Every act has its reverse.**

## Considered options

1. **Source-only, no plan store.** It cannot hold an assignment, an exception or a decision bound to a version. Kept as a valid mode, rejected as the only mode.
2. **A plan as a review setup or a practice.** A setup chooses what Practice Review measures. A plan states intent and timing. Merging them gives the plan judgment power and gives the setup dates. Rejected.
3. **A plan as a person's owned record (ADR 0157).** A goal is the person's own words. A plan is the author's intent. Rejected.
4. **A mutable plan that is edited in place.** Evidence and decisions then point at text that changed. Rejected.
5. **Publish applies to every assigned scope.** Work moves without an act. Rejected.
6. **A roster sync or invitations from the plan.** It makes Hephaestus a learning management system. Rejected.
7. **A solo project as a team project with one member.** It invents a team, team readers and a team place for one person. Rejected.
8. **Plan membership from provider roles.** An inherited or effective role, such as a tutor's role on the parent group, would make the tutor a learner. Rejected.
9. **Timing as one choice among window, work event and handoff.** A day of a course has a window, evidence and a handoff at once. Rejected.
10. **Plans in the practice repository (ADR 0118 sync).** It adds a second editor before one editor works. Rejected: [ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) ends the practice repository.
11. **A workspace-owned plan with immutable versions, separate checkpoint dimensions, explicit assignments to persons, solo projects and team projects, and a digest-bound confirmation (chosen).**

## Decision

### Three authorities

1\. **Editor authority, audience and confirmer are separate.**

| Authority | Who | May |
| --- | --- | --- |
| Editor | Workspace admins | Create, edit, publish, assign, reassign and withdraw plans |
| Audience | The people of an assigned scope (decision 13) | Read their Next up and schedule. Their work is matched. They link work and can leave a solo project binding |
| Confirmer | The handoff recipient that an assignment names | Record a handoff decision for that scope (decision 12) |

- No authority implies another. Editor authority gives no read of a person's links, decisions or Next up. Being in an audience gives no editor right.
- A recipient becomes a confirmer only after they accept the role in the app. Until the maintainer decides otherwise, a recipient is never staff in the sense of ADR 0125 decision 1: an instance admin, a workspace admin or a workspace owner. Each read and each new decision checks this again. A recipient who becomes staff reads nothing and records nothing while that role lasts.
- A confirmer reads only the handoffs named to them, the work version that each cites if they can read it, and the decision.
- A plan never changes who reads a review. A review keeps its own audience (ADR 0167 decision 3).
- An MCP client holds editor authority only, under its own scopes (ADR 0169). It never acts as an audience or a confirmer.

### The plan and its versions

2\. **A mentoring plan is a workspace-owned, optional object.**

- It belongs to a new domain module `plan` (ADR 0138). It reads practice versions through the `practices` SPI and scopes through the `project` and `workspace` SPIs.
- Every table carries a NOT NULL `workspace_id` from its first migration (ADR 0084).
- A plan has at most one draft and a list of plan versions.

3\. **A plan version never changes.**

- Publishing the draft creates the next version, numbered from 1.
- A version holds its intended results, its checkpoints, its date anchor and time zone, its non-working dates, an optional source reference, and the digest of its canonical file.
- **Withdraw** stops new assignments to a version. Its assignments, history and evidence stay. **Reinstate** reverses it.
- **Restore version N** publishes a new version equal to version N, with `restores_version = N`. Nothing reverts in place.
- An erasure that reaches a version's source text redacts that text (decision 8). It is the only change a published version admits.

4\. **A checkpoint has a stable key, a purpose and an intended result, and four independent dimensions.** Any combination is valid, and each dimension can be empty.

| Dimension | Question | Values |
| --- | --- | --- |
| Window | When | None; relative to the anchor in days or workdays; or absolute (a fixed date). The version's non-working dates are skipped for workdays |
| Applicability | To whom and to what | Which assigned scope kinds it applies to, and which work of the scope counts: its repositories, item kinds or document |
| Evidence | What counts | A closed list: work event rules (decision 10), a work version that a member links, a closed review of a named review setup, or none |
| Handoff | Who confirms | None, or a handoff to a person: the assignment names the recipient. It has its own window, for example the next workday after the checkpoint's window. The recipient confirms by an approval of the same item at the provider, or by a decision (decisions 10 and 12) |

- Criteria are references to existing practice versions, never copies.
- A checkpoint may name others in `after`. Only then does it wait for their confirmation. Without `after`, no checkpoint waits for another. Day 2 opens while day 1 waits for its tutor.
- A key that exists in two versions names the same checkpoint. The diff compares checkpoints by key.
- One-off expectation text is plan content only (decision 14).

5\. **One canonical file format and one validator.**

- A plan folder holds `plan.md`: closed YAML front matter and Markdown sections, in the shape of `practice.md` (ADR 0118 decision 1).
- The validator checks every save from the web app and MCP, every import and every export. It calls no model. It reports each problem with its field, and with file, line and column for a file.
- The file serves export, file import, MCP and tests. The web app never shows it to an author who does not ask for it.

6\. **Templates are catalog content.** The instance ships templates beside the practice catalog (ADR 0028). **Start from template** copies one into a new draft and records its id and version. A template names practices by catalog slug, and the draft resolves each slug to the workspace's current practice version. An unresolved slug is a validation problem, not a guess.

7\. **The web app sets up a plan from start to end.**

- It offers **Start from template**, **Import a plan file**, and **Paste a brief**.
- **Paste a brief** shows the pasted text beside a form of checkpoint rows. Deterministic helpers propose rows from headings, day labels and dates. Each proposed row reads "From the brief" until the author edits or confirms it.
- A later model extraction is one more proposer behind the same draft review. It needs its own decision. It never publishes.
- The author confirms three things before publication, each bound to the current draft version: the intended results, the date anchor, and the scope. Fields from a template can stay as the template gave them.
- Publication is refused while any field that came from a source or a paste helper is unconfirmed. The preview lists each one, and the author confirms or removes it. Thus, a published version holds no unconfirmed source text.
- Bulk match, preview and publication (decisions 15–20) are web app screens.

8\. **Text derived from a source does not outlive the source.**

- Each draft field that came from a source keeps its basis: the source item and version, or the author and time of a paste.
- An import stores no copy of the source beyond those fields. A preview is computed from the draft at each request and stores no text.
- When a source version becomes unavailable (deleted, withdrawn, no longer readable by the author), each unconfirmed draft field with that basis is cleared and reads "From a source that is no longer available". A new import from an available version derives it again.
- A confirmed field of a published version is the author's own published intent. It stays, and its source link reads "Source no longer available".
- When an erasure reaches the source, its derived text is redacted in drafts and in published versions alike, and marked as redacted.
- A paste is the author's own input. Its text follows the rules of other admin-written configuration.
- The config audit row of a draft change holds the changed field keys and a digest, never field text.
- Clearing a field also deletes each rehearsal run (ADR 0169) that read it.

### Facts and times

9\. **Three times stay distinct, and each fact has one owner.**

| Time | Meaning | Source |
| --- | --- | --- |
| Occurred at | When the event happened | The provider, or the person who records a decision |
| Learned at | When Hephaestus learned of it | The server clock at sync or write |
| Intended window | When the author meant it to happen | The plan version and the assignment's exceptions |

| Fact | Owner | Hephaestus keeps |
| --- | --- | --- |
| Work, its dates and its approvals | The provider: GitHub, GitLab, Outline, Figma | A reference, the version it read and the learned-at time. It writes nothing back |
| The dates and expectations of an intent | The author of the plan or the brief | The plan version, or the source reference with its version |
| A handoff decision | The person who records it | The decision record |
| A review and its coaching | Hephaestus | The review, unchanged by any plan |

No time is derived from another. Each view says which time it shows.

10\. **Code makes two separate matches for a checkpoint, or a person links the work.**

- **The learner-work match** finds the work that the checkpoint's evidence asks for. All four predicates hold:
  - *Evidence:* a closed kind: `PULL_REQUEST_OPENED`, `PULL_REQUEST_READY_FOR_REVIEW`, `PULL_REQUEST_MERGED`, `ISSUE_OPENED`, `DOCUMENT_VERSION`, `TEAM_ITEM_VERSION_SUBMITTED`, `REVIEW_CLOSED` (of a named review setup), with a closed cardinality, `FIRST` or `ANY`.
  - *Identity:* the author of the work is in the scope's audience through a verified linked identity. For `PULL_REQUEST_MERGED` and `REVIEW_CLOSED`, this is the author of the merged or reviewed work, not the person who merged it or started the review.
  - *Item:* the work is work of the scope (decision 13).
  - *Time:* the event's occurred-at time is inside the scope's window for that checkpoint, as the exceptions in force at that time set it. A later exception never moves an earlier event in or out of the window. An event after the window is shown as a fact, "{event} {date}, after the window", and is no candidate.
- **Four merge request facts stay distinct:** opened, ready for review, approved and merged. Each has its own provider time, and none implies another.
  - Ready for review occurs only at a webhook-delivered provider event: one that marks the merge request ready (`PullRequestReady`), or an opened event whose payload says that it is not a draft, each at the provider's time.
  - A draft merge request is not ready. An open merge request, a current non-draft flag, or a state that a sync finds, such as a merge request first seen by a sync, is not ready either: readiness then reads **Unknown**.
  - While readiness is Unknown, the learner can select **Mark as ready for review** on the merge request. That stores a link with the time of the act, never an earlier time. The recipient's handoff decision can also confirm it.
- **The handoff match** finds the confirmation of a handoff. Its predicates are separate from the learner-work match:
  - *Identity:* the named recipient's verified linked identity. The recipient was eligible (decisions 1 and 15) at the approval's occurred-at time, and need not be in the audience.
  - *Item:* the same item that the learner-work match found, or that a member linked, for this checkpoint, for example the same merge request. An approval of another item never matches.
  - *Evidence:* a `PROVIDER_APPROVAL` of that item, or a `checkpoint_decision` (decision 12).
  - *Time:* the approval's own occurred-at time, compared with the handoff window in force at that time. An approval after that window reads **Late**. A later exception, reassignment or window change never makes it read on time.
  - An approval that the provider reports with no time reads "Approved on GitLab, time not reported", with the learned-at time. It never reads on time.
  - An approval that the provider withdraws reads "Approval withdrawn on GitLab {time}", or "time not reported".
- An event that fits two scopes matches neither, and both show it as ambiguous.
- A match is computed at read time and never stored. It reads only events whose occurred-at time falls inside the span that it serves. The two approval cases below are the only exceptions.
  - A span is one assignment lineage on one plan version. A change of exceptions keeps the span, so a match that held stays, and the handoff match still reads approvals of that item.
  - A reassignment to another version starts a new span. An event under version 1 never matches version 2 again.
  - An approval given after the move, of an item that version 1 matched or that a member linked under version 1, belongs to version 1's span. It shows on version 1's history. Its **Late** label comes from version 1's handoff window, as the last version 1 assignment set it. For an equal checkpoint, Next up under version 2 shows it as "Under version 1". It never confirms a version 2 handoff.
  - An approval with no provider time belongs to the span of the earliest match or link of the item that it approves. Recipient eligibility is judged at its learned-at time. It reads "time not reported" and never reads on time.
  - *Changed on 2026-11-29: the two approval cases, links and late exceptions are stated (review follow-ups of #5599).*
- Without a match, a member of the audience links a work version. A link is stored with the plan version, the checkpoint key and the work version. **Unlink** reverses it.
  - A link counts for its checkpoint whatever the window, and it belongs to the span in which it was made. Next up shows the work's own time beside it, for example "after the window".
  - An exception recorded after an event never makes that event a match. To count work from before an extension, a member links it.
- The model may propose a link. It never records one. It never reads an acceptance, an approval or readiness from message text.

11\. **Nothing stores "met".** Facts are read at view time: a matched event, an approval at its provider time, a closed review.

12\. **A handoff decision is the only decision record.**

- `checkpoint_decision` holds the scope, the plan version, the checkpoint key, the recorder, the value (`ACCEPTED` or `RETURNED`), the occurred-at and learned-at times, an optional work version, and the evidence kind (`IN_HEPHAESTUS` or `OUTSIDE_HEPHAESTUS`).
- A new decision supersedes the earlier one. **Undo** is a superseding decision.
- Until the maintainer decides otherwise, only the named recipient records it, and only the audience of the scope and that recipient read it.
- Editors read no count of decisions, links or matches. Any later count needs the maintainer's decision and follows the small-count rules of ADR 0125 decision 14.
- Erasure of the recorder keeps the decision without the recorder's name.
- No model writes a decision.

### Scopes and assignment

13\. **A scope is a person, a solo project or a team project.**

- `PERSON`: one workspace member. Work of the scope is the person's own work.
- `SOLO_PROJECT`: one repository bound to its one verified learner. The module `project` keeps the binding in `project_solo_repository`, beside `project_team_repository` (ADR 0167). The binding names one repository item of a verified provider connection and one workspace member with a verified linked identity (ADR 0088) who holds a current grant on that repository. A repository has at most one active binding, and never both a solo binding and a team mapping. A person can have several solo projects. The binding changes no review's audience (ADR 0167 decision 3). It creates no team, no team reader and no team place.
- `TEAM_PROJECT`: a team project (ADR 0165). Its audience is its current members.
- A binding is an editor act with its reverse, **Unbind**. A later provider change does not change it. Editors see "Provider access changed" on it.
- The bound learner sees "This project is part of {plan}" and can select **Not my project**. That ends the binding and its assignment, and editors see it. The learner can **Undo** it for 24 hours, only while no newer binding or team mapping exists for the repository and the learner still holds a grant on it. **Undo** restores the binding and continues the same assignment lineage: the restored assignment names the ended one in `succeeds_assignment_id`, so the span, its matches, its links and its approvals stay. Events and approvals between **Not my project** and **Undo** count in that span, because the span continues. No assignment is active in that gap, so decision 10 judges those events by the windows and exceptions of the ended assignment. *Changed on 2026-12-07.* Mentor entries that the end made stale stay stale (decision 27). The undo is recorded, and editors see it. *Changed on 2026-11-29: Undo keeps the span.* A later bulk match puts that repository in **Excluded** with the reason `DECLINED_BY_LEARNER`. Only an `EXPLICIT` entry adds it back.

14\. **One-off expectations are plan content.** They are shown with their checkpoint. A later decision can give them to a review as context. They never become an observation, a standing or a count.

15\. **A plan assignment binds one scope to one plan version.**

- One plan can assign any number of scopes. A scope holds at most one active assignment of each plan.
- Other plans on the same scope are context. The preview shows "Also in {plan}", and Next up groups lines by plan. They never block an assignment.
- An assignment never changes. A change ends it and starts a new one with the reason and `succeeds_assignment_id`. A reassignment and a change of exceptions start a successor. Unassign, a binding end, a member leaving and a removed team project end the lineage without a successor. The one exception is the **Undo** of **Not my project** (decision 13): it adds a successor to the ended assignment.
- Exceptions shift relative windows of one scope, with a closed reason code (`JOINED_LATE`, `EXTENSION`, `OTHER`) and no free text. An absolute window never shifts, so a shared date stays shared.
- The assignment names the recipient of each handoff: a current workspace member who is not staff (decision 1). The recipient confirms only after accepting the role.
- When a member leaves, a binding ends or a team project is removed, its assignment ends with that reason.

16\. **Batch resolution runs under the editor's authority and sorts every candidate into one bucket.**

- Selectors: `EXPLICIT` (scope ids, or pairs of repository and learner that the editor enters), and `PROVIDER_GROUP` (decision 17).
- It reads only scopes and configuration identifiers that the editor may assign: scope ids, team project names, repository `owner/name`, account ids, provider logins and roles (ADR 0110 § Data contract).

  | Bucket | Meaning | Default |
  | --- | --- | --- |
  | Matched | For assign: one scope, or one proposed solo binding, with no active assignment of this plan. For reassign and unassign: a scope on the source version | Changed when the editor confirms |
  | Unmatched | No assignable scope. A repository whose learner has not signed in reads "No verified Hephaestus account yet" | Not assigned |
  | Ambiguous | One candidate that fits more than one scope, for example a repository with two direct members | Not assigned until the editor picks one |
  | Conflicting | For assign: a scope on another version of this plan. For every act: a scope that is ending | Not changed; only a reassignment moves it |
  | Unchanged | For assign and reassign: a scope already on the target version | Not changed |
  | Excluded | A discovered candidate that automatic selection never takes: shared into the group, outside the subgroup policy, or declined by its learner (`DECLINED_BY_LEARNER`) | Not assigned. Only an `EXPLICIT` entry adds it |

- It never invites anyone. It creates no account, membership or team project. It creates a solo binding only when the editor confirms it.
- A learner who signs in later is matched by the next bulk match. An editor runs it again; nothing assigns by itself.
- A link or a decision under the source version never blocks a reassignment. It reads as decision 21 says.

17\. **A provider group listing is discovery, not a cohort roster.**

- The cohort is only the set that the editor confirms. A later change in the group assigns nobody.
- Candidates are the synced repositories of the verified connection whose own path is under the group. A candidate's key is the verified provider instance plus the provider's project id. No match uses a name or a path. Two projects with one name are two candidates.
- A repository that the workspace syncs through another group, or that is shared into the group from another namespace, is **Excluded**. The resolution compares the project's own path with the group's, never a listing.
- The selector states its subgroup policy, `INCLUDE` or `EXCLUDE`. It has no default. A missing policy is a validation problem.
- Plan audiences never come from provider roles. Discovery may propose a solo binding only when exactly one current workspace member with a verified linked identity holds a direct grant on the project itself.
  - The direct fact sits beside the effective `repository_collaborator` row, which keeps one person at their highest access level. It is stored as overlapping grant rows, or as separately verified direct provenance, with the time of the listing that verified it.
  - One exclusive relation value on the effective row never replaces it. GitLab collapses a direct grant under a higher inherited role into one effective membership, so such a value would erase a direct fact that still holds.
  - After a failed or partial listing, or one that hit a permission limit, the direct fact is unknown for matching. It is never removed as absent, it never ends a binding, and it never drives a proposal, a new binding or an assignment. An existing binding stands on the editor's confirmation, not on the direct fact.
  - Today `repository_collaborator` stores direct and inherited grants alike, so no proposal runs until the direct fact exists (#5605).
  - *Changed on 2026-11-29: this replaces an exclusive `relation` column (`DIRECT`, `INHERITED`, `SHARED_GROUP`) on the effective row (#5605).*
- Inherited, effective and shared-group grants never count, and a workspace admin is never proposed. The editor confirms each proposal. An inherited grant never makes anyone a learner, a matched author or a recipient. An editor may still name that person as a recipient under decision 15.
- The excluded list shows a candidate's name or path only to an editor whose own linked identity holds a grant on that repository. Otherwise it shows the count and the reason code. The web app and MCP return the same shape.
- Discovery reads the synced rows of the verified connection. It makes no provider call or write and reads no learner record.

### Publication

18\. **Publish, assign and reassign are separate acts.** One confirmation can publish and assign together. None moves an existing assignment. **Reassign** names the source version, the target version and the scopes, and its default selection is empty. **Unassign** reverses assign.

19\. **Every confirmation starts from a server preview and binds its digest.**

- The preview holds the version diff (by checkpoint key; a changed criteria reference reads "not comparable"), the assignment diff, the solo bindings to create, the exceptions, the recipients, the bucket counts and the other plans on each scope. It saves nothing.
- Its `previewDigest` covers the plan, the draft or target version, the act, the resolved scopes with their from and to versions, the bindings, the exceptions, the recipients and the editor's account id.
- The confirmation sends the digest in `If-Match`. The server recomputes the preview in the transaction. A difference answers 409 and changes nothing.
- Each confirmation requires the workspace admin role, `@RequiresRecentSignIn` and the admin passkey policy. A different admin gets a different digest.
- Each carries a `requestKey`. The same key and digest return the first receipt. The same key with other input answers 409 (ADR 0167 decision 1).
- An MCP client never confirms. It hands a prepared preview to the editor's browser (ADR 0169 decision 7).

20\. **Each confirmation writes one activation receipt.** A `plan_publication` row holds the request key, the act, the plan version, the assignments and bindings started and ended, the bucket counts, the digest, the editor, the time and the preparing MCP grant, if any. The act's `config_audit_event` row points to it in the same transaction. A receipt holds no person's links, decisions or Next up. A member of the audience sees "Plan assigned on {date}, version {n}", not who assigned it.

### Republish cases

21\. **These cases hold.**

| Case | Result |
| --- | --- |
| Version 2 is published while scopes are on version 1 | Their assignments stay. Editors see "A newer version exists". The audience sees no change |
| Evidence was matched or linked under version 1 | It keeps version 1 and its checkpoint key. For an equal checkpoint, Next up under version 2 shows it as "Under version 1". It never matches again |
| A handoff was decided under version 1, then the scope moves to version 2 | With an equal checkpoint (same key, criteria references and evidence), it reads "Decided under version 1". Otherwise "Decided under version 1, not comparable". Never orphaned, copied or applied again |
| Criteria references changed | Comparisons across the change read **not comparable**, never a trend |
| A checkpoint was removed | History keeps it. Next up under the new version does not show it |
| Evidence was withdrawn | **Evidence no longer available**, never zero problems and never improvement (ADR 0165 § Withdrawal and erasure) |
| Old history is read | Only under the current authorization and withdrawal rules |
| A reassignment inside an open window | Effective from the confirmation. Facts and decisions whose occurred-at time precedes the confirmation keep their version |
| Two editors publish from one draft | The draft version guard admits one. The other gets 409 |
| A preview is stale | 409 with a new preview |
| A confirmation is sent twice | One receipt |

### Views

22\. **Next up and the context schedule are projections.**

- The server computes Next up at read time from the version, the assignment and its exceptions, the matched and linked facts, the decisions and the current time. It stores nothing and calls no model.
- Each line states a fact and names its time: "Not started", "Open until {date}", "Merge request opened {date} (GitLab time)", "Ready for review {date}", "Readiness unknown", "Waiting for {recipient} until {date}", "Approved by {recipient} on GitLab {date}", "Accepted by {recipient}", "Window ended {date}".
- It never grades the learner: it never says missed, failed, overdue or done. The one timing label is **Late**, on a handoff confirmation that came after its handoff window (decision 10).
- A schedule is named for its context, such as **Course schedule**, and lists the version's checkpoints with no person's state. A plan without windows has no schedule.
- A link to a review opens the existing review read model, under its audience check.
- Next up sends nothing. A checkpoint never creates a check-in, a contact or a review.

23\. **Readers are separated by authority.**

| Reader | Reads |
| --- | --- |
| Editors | Drafts, versions, diffs, assignments, bindings, exceptions, recipients and receipts. No count of a person's state |
| The audience of a scope | Their Next up, links, decisions, version and schedule |
| A confirmer | The handoffs named to them, each cited work version that they can read, and the decision |
| Instance staff by elevation | Nothing of a person (ADR 0164) |

24\. **A plan creates no review, schedule, check-in, contact, provider write or model call.** Only a rehearsal (ADR 0169) calls a model, on synthetic data.

### Plan to mentor

25\. **A checkpoint is active for a scope** when its assignment is active, it applies to the scope, and one of these holds:

- its window is open;
- it waits for its handoff, until a decision or a recipient's approval, or until the handoff window ends;
- it has no window, and its evidence does not exist yet or its handoff is not decided.

A checkpoint with no window, no evidence and no handoff is never active.

26\. **The audience of a scope can see what the mentor may know.** "What Hephaestus used" (ADR 0157 decision 8) lists each checkpoint that an answer read, under **Read**.

27\. **The mentor's context packet gets the active checkpoint through one typed server read.**

- `PlanReads.activeCheckpointsForTurn` serves the COMMITMENTS section of ADR 0163 with the item kind `PLAN_CHECKPOINT`. The item is labelled as the author's intent, not the person's commitment. It drops before the person's own goals and agreements when the section is over its cap.
- The read holds only when, at packet build: the feature is on; the turn's owner is in the scope's audience now; the assignment is active; and the place fits the scope. A `PERSON` or `SOLO_PROJECT` checkpoint enters only the person's own app turns, and a Slack DM turn only under the personal grant of [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md). A `TEAM_PROJECT` checkpoint enters only turns of that team's place (ADR 0165). No shared channel receives one. Editor authority admits nothing.
- The item carries the plan, the version, the assignment and the checkpoint key. Its basis is bound before the bytes leave the server (ADR 0128), and ADR 0163 checks it again at result commit and render.
- It holds the purpose, the intended result, the window, the evidence kinds, the one-off expectation and the facts of decision 11 for this scope. It holds no other scope, recipient list, exception of another scope or count.
- The mentor never writes a link, a decision or "met". It may propose a link, which the person confirms.
- **A version change.** A reassignment or a changed exception starts a successor assignment (decision 15). The next packet reads it. Earlier answers keep "Based on plan version {n}" and stay valid.
- **Access withdrawn.** When an assignment lineage ends without a successor, or a member leaves the team or the workspace, or the feature turns off, the next packet holds nothing of the plan. Each entry whose basis holds that lineage becomes stale: it stays in the owner's app view and never reaches a model, Slack or an export again. A running turn that read it stops at the scope fence, as for a forgotten record (ADR 0157 decision 6).
- **Source withdrawn or erased.** Text that decision 8 cleared never reaches the mentor. An erasure redaction of version text also makes each entry stale whose basis holds that text.

### Storage and release

28\. **Person data follows the release rule.** Assignments of `PERSON` and `SOLO_PROJECT` scopes, solo bindings, exceptions, recipients, links, decisions, receipts (`plan_publication`) and MCP handoffs (ADR 0169) are person data: export, erasure and workspace purge. A receipt holds counts and ids only, and an erasure nulls the account ids in it. Their tables and deleters ship in one release, their erasure registration in the next, and their first writer after that. Plans, drafts, versions and templates are workspace configuration.

29\. **The feature ships dark.** `hephaestus.mentoring-plans.enabled` is `false` by default. It is not part of the 1.0 release check or of any January proof.

### Surfaces

| Surface | Decision |
| --- | --- |
| Integrations | GitHub and GitLab: pull or merge requests opened, marked ready (`PullRequestReady`) and merged, and approvals, from synced rows and events. Where an adapter gives no ready event, readiness reads Unknown; project grants from `repository_collaborator`, with the direct fact kept beside the effective row. Outline: a document version as evidence or as a brief. Figma and Apollon: a submitted team item version (ADR 0165). Slack: not supported as evidence or as a brief. No adapter writes back |
| Runtime roles | Server role only |
| Wire contract | Plan, draft, version, preview, confirmation, receipt, binding, Next up and decision DTOs in `server/openapi.yaml` and both generated clients |
| Schema | Tables of module `plan`, and `project_solo_repository` in module `project`. ERD and changelog from `db:draft-changelog`. Data map rows for each person-data column |
| Destinations | Feedback on the work, the Practice profile and conversations do not change. Next up is a new app view. The mentor reads active checkpoints under decision 27 |
| Reverse states | Remove draft, withdraw and reinstate, restore as a new version, unassign, reassign forward, bind and unbind, Not my project, remove an exception, unlink, supersede a decision |
| Both admin consoles | Workspace console only. The instance console shows the flag and the shipped templates |
| UI states | Each new component ships stories for empty, loading, error and refused states |
| Docs | Admin guide: plans, templates, paste a brief, bulk match, publication. User guide: Next up. Contributor guide: module `plan`, add a template. Both glossaries with the first change that ships each term |
| Release note | One changeset for each shipped change |

### Vocabulary (proposed to the vocabulary owner)

| Use | Instead of | Why |
| --- | --- | --- |
| Plan version | revision | **Practice version** avoids "revision" |
| Intended result | outcome | **Outcome** is the value of an observation |
| Plan assignment | scope assignment | **Review scope** selects what gets reviewed |
| Checkpoint | — | A checkpoint never contacts anyone; a check-in does |
| Handoff to a person | handoff | A sealed review hands off to the mentor (ADR 0160) |
| Solo project | — | A repository bound to its one learner; not a team project |
| Course schedule, or another context name | schedule | A review can have the origin `SCHEDULE` |

## Consequences

- Good: an instructor sets up 50 solo projects in the web app with one plan, three draft confirmations, one preview and one publication confirmation. Learners who sign in later join through the next bulk match.
- Good: no evidence and no decision changes meaning when the plan changes. Rollback is a forward version.
- Good: the web app, files and MCP share one validator and one set of handlers.
- Good: the mentor knows the active checkpoint only while the person may know it, and the person sees that it did.
- Bad: a new module, about ten tables and several person-data stores, each under the release rule.
- Bad: editors maintain solo bindings and handoff recipients. The proposal rule covers only the common case, and it waits for the direct fact (#5605).
- Bad: editors see no counts. A staff overview needs a later decision.
- Bad: Next up is computed at every read. A cache needs its own decision.
- Bad: the paste helpers propose rows from structure only. A brief without headings or dates needs typing.

## Confirmation

Not enforced yet. The pull request that ships each part adds its check:

- `PlanFileRoundTripTest`: every template and every fixture of the appendix parses and serializes to an equal definition.
- `PlanVersionImmutabilityDatabaseTest`: an update of a published version fails in the database, except an erasure redaction.
- `PlanCheckpointDimensionsTest`: every combination of the four dimensions validates; a checkpoint without `after` never waits (fixture INTRO-9).
- `PlanSourceWithdrawalTest`: fixture F5c.
- `PlanBatchResolutionTest`: fixture F9, with each subgroup policy and with none, on synced collaborator rows that hold the inherited tutor.
- `NextUpMatchWindowTest`: an event outside its window, an event of an earlier assignment span, and two events under `FIRST` and `ANY` (fixture INTRO-9).
- `MergeRequestReadinessTest`: fixture F2b; opened, ready, approved and merged stay four facts; a draft or a bare non-draft flag never reads ready.
- `HandoffMatchTest`: fixtures INTRO-9, F1 and the F9 variant; only the named, eligible recipient's approval of the same item matches; a late approval reads **Late** after any later exception.
- `PlanPublicationIntegrationTest`: a stale digest, another editor's digest and a reused `requestKey` with other input change nothing; publish moves no assignment.
- `PlanRepublishCasesTest`: one test for each row of decision 21.
- `NextUpProjectionTest`: each fixture gives its expected Next up and names its times; no model client is reachable from the projection.
- `PlanAuthorityTableTest`: each route for an editor, a member of the audience, a recipient, another member, a removed member, an elevated instance admin and a guessed id; another workspace gets the same 404 as a missing id.
- `PlanMentorContextTest`: decision 27 for each scope kind and place, a version change and each withdrawal.
- The generated staff-route sweep returns no account id beside a person's link, decision or Next up.
- `DataIsolationArchitectureTest`, `WorkspaceTableColumnIntegrationTest` and `PersonalDataMapArchTest` cover every new table.

## Revisit trigger

- Briefs that the paste helpers cannot structure become common.
- A scope kind beyond a person, a solo project and a team project is needed.
- Next up reads become too slow for a plan of 50 scopes.
- The maintainer decides who records a handoff decision, who reads it, whether a workspace admin can be a recipient, and whether editors see counts.

## Sources

- [RFC 9110 § 13.1.1](https://www.rfc-editor.org/rfc/rfc9110#section-13.1.1): `If-Match` makes a change conditional on what the client saw. Decision 19 binds a confirmation to its preview.
- [GitLab, Groups API: list projects](https://docs.gitlab.com/api/groups/#list-projects): a group listing can include projects shared to the group (`with_shared`) and leaves out subgroups unless asked (`include_subgroups`). Decision 17 therefore decides by the project's own path, never by a listing, and requires a subgroup policy.
- [Martin Fowler, Bitemporal History](https://martinfowler.com/articles/bitemporal-history.html): an event has the time it happened and the time the system recorded it. Decision 9 keeps both and adds the author's intended window.

## Appendix: fixtures

All data is synthetic: learners `student-01` … `student-50`, tutors `tutor-a`, `tutor-b` and `tutor-c`, editors `admin-a` and `admin-b`, the provider instance `gitlab.fixture.invalid`. The clock zone is Europe/Berlin. Each fixture states the three times separately and checks that Next up never says missed, failed, overdue or done, and says **Late** only on a handoff confirmation after its window. A fixture is a canonical file in the test tree, not a connector. The topology of F9 and INTRO-9 is an assumption; confirm it against the approved aggregate course configuration when it is available, with counts and structure only and no learner records.

**P-GENERIC** (the generic fixture). Anchor Monday 2027-03-01. Checkpoints: `first-mr` (window weeks 1–2, evidence `PULL_REQUEST_OPENED`, first only), `design-note` (window weeks 2–3, evidence `DOCUMENT_VERSION`), `tutor-handoff` (window week 4, handoff to a person). Version 2 changes the criteria of `design-note` and adds `retro` (week 6).

**INTRO-9** (the intro course). Anchor Monday 2027-03-01, workdays, no non-working dates. D1 to D9 are workdays 1 to 9. Each day is its own checkpoint with its own purpose. The learner-work evidence of `d1` to `d4` is the day's merge request **ready for review** in the learner's solo project. Its handoff is an approval of that same merge request by the named tutor on the next workday.

| Key | Purpose and intended results | Window | Evidence | Handoff | `after` |
| --- | --- | --- | --- | --- | --- |
| `d1` | Setup, first view, problem statement, backlog | workday 1 | `PULL_REQUEST_READY_FOR_REVIEW`, `FIRST`; `ISSUE_OPENED`, `ANY` (shown, not required) | tutor, workday 2 | none |
| `d2` | Analysis object model, prioritized lightweight GitLab issues, paper mockups, scaffold or core | workday 2 | `PULL_REQUEST_READY_FOR_REVIEW`, `FIRST`; `ISSUE_OPENED`, `ANY` (shown) | tutor, workday 3 | none |
| `d3` | Refine the analysis object model and the backlog, give and respond to review, continue the app | workday 3 | `PULL_REQUEST_READY_FOR_REVIEW`, `FIRST`; a linked work version for the review given | tutor, workday 4 | none |
| `d4` | Subsystem decomposition, continue the app | workday 4 | `PULL_REQUEST_READY_FOR_REVIEW`, `FIRST` | tutor, workday 5 | none |
| `d5-8` | Continue the app | workdays 5–8 | `PULL_REQUEST_MERGED`, `ANY` | none | none |
| `d9-demo` | Demo | absolute 2027-03-11 | none | tutor, absolute 2027-03-11 | none |
| `d9-delivery` | Delivery | absolute 2027-03-11 | `PULL_REQUEST_MERGED`, `FIRST` | tutor, absolute 2027-03-11 | none |

The assignment names `tutor-b`, a workspace member who is not staff and who accepted the role, as the recipient of every handoff of every learner, except `student-08` (`tutor-a`, the F9 variant) and `student-12` (`tutor-c`).

| Case | Expect |
| --- | --- |
| `student-03` opens the D1 merge request as a draft on D1 at 11:00 and marks it ready at 15:00 | `d1`: "Merge request opened D1 11:00 (GitLab time)" and "Ready for review D1 15:00 (GitLab time)", then "Waiting for tutor-b until D2". The opened fact alone never satisfies `d1` |
| On D2 at 09:00, `tutor-b` has not approved | `d2` reads "Open until D2". It does not wait for `d1` |
| `tutor-b` approves that same merge request on D2 at 10:00; Hephaestus learns it at 10:05 | `d1`: "Approved by tutor-b on GitLab D2 10:00 (GitLab time)", with the learned-at time in the detail. `tutor-b` is not in `student-03`'s audience, and the match holds |
| `tutor-b` approves a different merge request of `student-03` instead | No handoff match for `d1` |
| A variant with `after: [d1]` on `d2` | `d2` reads "Starts after d1 is confirmed" until the approval |
| `student-03` opens a second merge request on D2 and marks it ready on D2 | It is a candidate for `d2` only. The D1 merge request is no candidate for `d2`, because its ready event is outside `d2`'s window |
| `student-03` merges on D10 for `d9-delivery` | "Merge request merged D10, after the window". `d9-delivery` has no learner-work match |
| `student-50` starts on D3: exception `JOINED_LATE`, 2 workdays | `d1`–`d4` and `d5-8` shift by 2 workdays for `student-50` only. `d9-demo` and `d9-delivery` stay on 2027-03-11 for everyone. `student-50`'s `d5-8` ends on 2027-03-12, after the presentation; this is expected and shown as a fact |
| One plan for all 50 solo projects | One version and 50 assignments, one receipt |

**F1 — A late tutor.** Under INTRO-9, `student-07`'s D2 merge request is ready for review on D2. `tutor-b` approves that same merge request on D4 at 14:00, and Hephaestus learns it on D5 at 08:00. Next up shows "Approved by tutor-b on GitLab D4 14:00 (GitLab time)" with the label **Late**, because the handoff window was D3. The learned-at time is in the detail. On D6, `admin-a` adds an exception for `student-07` that would put the D2 handoff window on D4. The approval still shows, because the exception keeps the span, and it still reads **Late**: it is judged against the window in force on D4 at 14:00. Meanwhile `d3` and `d4` were open on their own days. Code writes no decision row.

Variant: `student-07` is reassigned to plan version 2 on D3, and `tutor-b` approves the D2 merge request on D4. The approval shows on version 1's history and reads **Late** by version 1's D3 window. Version 2 keeps `d2` equal (same key, criteria references and evidence), so under version 2 `d2` shows it as "Under version 1", and no version 2 handoff is confirmed. Variant: GitLab reports the approval with no time. It reads "Approved on GitLab, time not reported" with the learned-at time, and never reads on time.

**F2 — No approval.** `student-12`'s merge request is merged without an approval, and `tutor-c`, the named recipient, comments "LGTM, accepted". Next up shows "Merge request merged {time}" and "No approval on GitLab". The merge confirms no handoff. No fact and no decision exist, and no model reads the comment.

**F2b — Readiness.**

- `student-15` keeps the D1 merge request as a draft all day. `d1` reads "Merge request opened D1 (GitLab time)" and "Not ready for review". The draft never satisfies `d1`.
- `student-16`'s merge request was opened before the workspace synced it, and the sync holds only its current non-draft flag, with no ready event and no opened event. `d1` reads "Readiness unknown" with **Mark as ready for review**. A non-draft flag alone satisfies nothing.
- `student-16` selects **Mark as ready for review** on D1 at 16:00. `d1` reads "Marked ready by you D1 16:00", with that time and no earlier one.
- `student-17` marks a merge request ready on D1 and back to draft on D1 at 17:00. The ready fact stays with its time, and the later draft fact is shown beside it.

**F3 — Paper evidence.** `tutor-b`, who accepted the recipient role in the app, records `ACCEPTED` with `OUTSIDE_HEPHAESTUS` for `student-19`. Next up shows "Accepted by tutor-b. Evidence outside Hephaestus". No observation, standing or count changes. `admin-a` sees no count and no decision. **Undo** writes a superseding decision. Erasure of `tutor-b` keeps the decision without the name.

**F4 — A late student.** The INTRO-9 exception case. Erasure of `student-50` removes the assignment, exception, binding, links and decisions. The receipt keeps its counts and no account id.

**F5 — A version 2 source.** The brief is an Outline document at version 3, cited by plan version 1. It changes to version 4. The plan page shows "The brief changed". Nobody moves. `admin-a` imports version 4, confirms, and publishes plan version 2 without assignment. Then a reassignment of 45 scopes from version 1 to version 2: 45 matched. Three of them have a `design-note` link under version 1, and the criteria changed, so their history reads "Linked under version 1, not comparable". The links do not block the move. A second confirmation with the same `requestKey` returns the first receipt. The same key with 44 scopes answers 409. **Restore version 1** publishes version 3.

**F5b — Withdrawn evidence.** A team scope's submitted version that a checkpoint cites is withdrawn. Next up reads "Evidence no longer available", never zero and never improvement.

**F5c — A withdrawn source.** The draft holds two unconfirmed rows and one confirmed row from Outline document version 4, and a published version 2 holds confirmed text from the same source. The document is deleted.

- The two unconfirmed rows are cleared and read "From a source that is no longer available". No preview, import record or draft history keeps their text. The config audit rows of the earlier draft changes hold field keys and digests only. A rehearsal run that read the rows is deleted.
- The confirmed draft row and version 2's text stay. Their source link reads "Source no longer available".
- An import from the deleted source is refused with a reason code.
- Variant: an erasure reaches the document. Its derived text is redacted in the draft and in version 2, and marked as redacted.
- A mentor turn after the deletion receives none of the cleared text.

**F6 — A non-course handoff.** One `PERSON` scope, no repository, no course, no window. One checkpoint: "A named person accepts the handover", evidence `DOCUMENT_VERSION` of an Outline note, handoff to `tutor-a`. The plan has no schedule, and nothing is due. `tutor-a` records `ACCEPTED` citing document version 2. The document link shows only if `tutor-a` can read it.

**F7 — Cross-workspace denial.** For each plan record, `admin-b` of workspace B gets the same answer as for a random id, over REST and over an MCP grant of B with all plan scopes. A resolution in B never returns a scope, login or project of A.

**F8 — Authority denial.**

| Actor | Attempt | Expect |
| --- | --- | --- |
| `student-07` (audience) | read the draft, a version's editor view, assignments, receipts | the same 404 as a missing id |
| `student-07` | read `student-12`'s Next up | 404 |
| `admin-a` (editor) | read `student-07`'s links, decisions, Next up, or any count of them | refused |
| `admin-a` | name `admin-a` or another workspace admin as a recipient | refused until the maintainer decides |
| `tutor-a`, named but not yet accepted | record a decision | refused until `tutor-a` accepts the role |
| `tutor-b` (not the recipient) | record a decision for `student-12` | refused |
| an instance admin with a plain membership | be named as a recipient | refused (staff) |
| `tutor-b`, promoted to workspace admin | read or record a handoff | refused while the role lasts |
| an elevated instance admin | read a person's Next up or decision | refused |
| `admin-a` | confirm with a stale digest or with another editor's digest | 409, nothing changes |
| a team grant of ADR 0166 | any plan route | refused |

**F9 — Provider fixture.** One verified GitLab connection to `gitlab.fixture.invalid`.

| Object | Ids | Shape |
| --- | --- | --- |
| Group `course-2027` | group 100 | `tutor-a` is Maintainer of the group, so GitLab gives `tutor-a` an inherited role on each project below |
| `course-2027/solo-01` … `solo-48` | projects 1001–1048 | `student-nn` holds the only direct grant on `solo-nn` |
| Subgroup `course-2027/late` with `solo-49`, `solo-50` | group 101, projects 1049–1050 | `student-49`, `student-50` hold the direct grants |
| `other-dept/solo-07` | project 2007 | in namespace `other-dept`, which the workspace also syncs as a second selected group; shared into group 100; same name as `solo-07` |
| `solo-23` | project 1023 | its direct member `student-23` has not signed in to Hephaestus yet |
| `solo-31` | project 1031 | two direct members with verified identities |
| `solo-05` | project 1005 | already bound and on P-GENERIC version 1 of this plan |

| Policy | Matched | Unmatched | Ambiguous | Conflicting | Excluded |
| --- | --- | --- | --- | --- | --- |
| `INCLUDE` | 47 | `solo-23` | `solo-31` | `solo-05` | `other-dept/solo-07` |
| `EXCLUDE` | 45 | `solo-23` | `solo-31` | `solo-05` | `other-dept/solo-07`, `solo-49`, `solo-50` |
| none | — | — | — | — | a validation problem; no preview |

In every case:

- The fixture runs on synced `repository_collaborator` rows in which `tutor-a` holds an inherited grant on all 50 projects. No project becomes ambiguous because of `tutor-a`, and `tutor-a` is never proposed.
- Variant: `student-29` holds a direct Developer grant on `solo-29` and an inherited Maintainer grant through a Maintainer role on the course group. The effective row reads Maintainer, the direct fact stays, and `solo-29` is still proposed for `student-29`.
- Variant: the direct listing of `solo-30` fails, returns a partial page, or hits a permission limit, and `solo-30` has no binding yet. Its direct fact is unknown for matching, so `solo-30` reads Unmatched with "Direct grant not verified", and nothing is proposed or bound from the stale fact.
- Variant: the same failure, but `solo-30` was bound earlier. The binding stays, and `solo-30` lands in its normal bucket, because the binding rests on the editor's confirmation and not on the direct fact.
- `solo-23` reads "No verified Hephaestus account yet". After `student-23` signs in, a second bulk match shows `solo-23` as Matched and nothing else changes.
- Keys are (`gitlab.fixture.invalid`, project id). Renaming `solo-07` changes nothing, and project 2007 never matches `student-07`.
- `tutor-a` is never a learner or a matched author, and no resolution names `tutor-a` as a recipient by itself.
- Variant: `admin-a` explicitly names `tutor-a` as the recipient for `solo-08`, and `tutor-a` (a workspace member, not an admin) accepts the role in the app. `tutor-a`'s approval of `student-08`'s ready merge request then matches the handoff. The inherited GitLab role played no part: without the explicit name and the acceptance, the same approval matches nothing.
- A project added to the group after the confirmation is assigned to nobody.
- No invitation, account, membership or team project row exists. Solo bindings exist only after the confirmation.
- `admin-a`'s linked identity holds no grant on project 2007, so the excluded list shows "1 project excluded: shared into the group" with no name, path or id. An editor who can read it sees `other-dept/solo-07`. The web app and MCP return the same shape.
- If `student-12` is also in another plan, the preview shows "Also in {plan}" and assigns `solo-12` anyway.
- `student-14` selects **Not my project**: the binding and its assignment end, and editors see it. The next bulk match lists `solo-14` as Excluded (`DECLINED_BY_LEARNER`). An `EXPLICIT` entry adds it back. Variant: `student-14` selects **Undo** within 24 hours. The binding returns in the same lineage, and the earlier matches and approvals still show.

**F10 — Idempotency and rollback.** A confirmation sent from two tabs gives one receipt. Unassign of 3 scopes and assign of the same 3 give two receipts, and history keeps both.

**F11 — Mentor context.** `student-03` asks in the app on D2. The packet holds `d2` and the waiting `d1` as `PLAN_CHECKPOINT` items, and "What Hephaestus used" lists them. `admin-a` asks in their own app turn and receives no checkpoint of `student-03`. After a reassignment to version 2, the next turn reads version 2, and the earlier answer reads "Based on plan version 1" and is not stale. A changed exception does the same. After **Unassign**, `student-03`'s next turn holds no checkpoint, and the earlier answers are stale in their view. A Slack DM turn without the personal grant receives no checkpoint.
