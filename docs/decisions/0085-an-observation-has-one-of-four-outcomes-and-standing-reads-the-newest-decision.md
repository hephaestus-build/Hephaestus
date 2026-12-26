# ADR 0085: An observation has one of four outcomes, holds one current claim while its sources stay unchanged, and standing reads the newest decision

**Status:** Accepted
**Date:** 2026-11-10
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0050](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0050-one-practice-standard-one-outcome.md), [ADR 0056](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0056-one-practice-model-for-items-and-scans.md), [ADR 0065](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0065-standing-counts-the-newest-observation-of-each-item.md)

**Amended by:** [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (standing skips observations sealed in feedback mode Off), [ADR 0167](0167-a-project-has-one-reviews-workflow.md) (one Reviews workflow).
The [amendment of 2026-12-07 to ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-07-a-new-practice-version-and-standing) keeps standing within one standard.

**Builds on:** [ADR 0055](0055-practice-scripts-use-one-result-contract.md), [ADR 0064](0064-one-evidence-contract-for-every-producer.md), [ADR 0070](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0070-1-0-is-a-cutover-release.md)

**Relates to:** [ADR 0051](0051-practices-across-the-workspace-counts-developers.md), [ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md), ADR 0086

## Context

Three ADRs and four amendments described the practice model.
ADR 0050 named outcome values and definition fields that main does not use. ADR 0069 replaced the currentness rule of ADR 0056, and ADR 0065 changed its standing rule.
This ADR states the model at 1.0 as rules: practice, item, review, observation, outcome and standing.
The [product vocabulary](../contributor/practice-feedback-language.mdx), the [review glossary](../contributor/practice-review-glossary.mdx) and the [data model](../contributor/practice-feedback-schema.mdx) own the terms and the tables. Code calls an observation `Result`.

## Decision drivers

- A claim about someone's work stays inside captured and admitted evidence (non-negotiable 1).
- Irrelevant work, unresolved evidence and failed capture stay three different facts.
- One model serves persistence, runtime, API, UI and evaluation, for items and for scans.
- The database enforces the invariants, so every writer obeys them.

## Considered options

1. **Presence × desirability, or Met and Not met only.** The matrix makes each reader reverse the meaning of absence. Two values turn irrelevant work and open questions into false failures.
2. **Provider-specific records, or a parallel scan model.** Job cleanup deletes product history. Two outcome enums and two report readers must agree.
3. **One neutral item, review and observation model with four outcomes, and domain meaning at the boundary (chosen).**

## Decision

1. **A practice version is immutable.** A practice belongs to one workspace and points to its current version. A definition change creates a new version. The database generates the name and the review digest.
   Enforced by: the trigger `practice_version_immutable`, `PracticeVersionTest` and `PracticeVersionServiceIntegrationTest#shouldChangeTheDigestWhenCriteriaChange`.
2. **A definition has one closed shape.** Its fields are `name`, `reviewOn`, `appliesWhen`, `about`, `reads`, `reviewedBy`, `criteria`, `script`, `scan`, `lineNotes` and `guidance`. The item descriptor decides which events, states and roles are valid.
   Enforced by: `PracticeDefinition` (no additional properties), `ReviewOnTest` and `PracticeDefinitionValidatorTest#shouldRefuseEventsAndRolesThatTheExactItemDescriptorDoesNotOffer`.
3. **The review digest covers only what changes a judgment:** `name`, `guidance.whyItMatters`, `appliesWhen`, `about`, `reads`, `reviewedBy`, `criteria`, `script` and `scan`. An edit of `reviewOn`, `lineNotes` or other guidance keeps the digest.
   **Amended 2026-12-15.** The agent reads the name and the reason with the criteria. Version 7 of the digest includes both, so a change to either changes the standard. The upgrade refreshes the generated digest on each stored version. The version and its growth points keep their original comparability classes ([ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md)).
   **Amended 2026-12-19.** The review asks the questions of a practice, and their answers decide the outcome. The digest of a definition with questions is version 8 and includes them, in their order. A definition without questions keeps its version 7 digest, so its observations stay current across the upgrade.
   Enforced by: `PracticeVersionServiceIntegrationTest#shouldStartANewDigestAndClassWhenAQuestionChanges`, `PracticeVersionServiceIntegrationTest#shouldKeepTheDigestAcrossOtherGuidanceEventAndDeliveryEdits` and `PracticeVersionServiceIntegrationTest#shouldChangeTheDigestWhenOnlyTheReasonGivenToTheReviewerChanges`.
4. **A state selection matches strictly.** An empty `reviewOn.state` selects every state. Values in one dimension are alternatives, and every selected dimension must match. A missing fact does not match.
   Enforced by: `FeedbackGateIntegrationTest#shouldAdmitAnyStateWhenTheVersionRequiresNone` and `#shouldRefuseChangedWorkAndClosedWorkAgainstThePersistedStateFilter`. No test names the missing-fact case.
5. **An item is neutral, and its domain gives it meaning.** An item has a workspace, a kind such as `scm.pull_request`, and an adapter-owned identity. A file has a repository parent and a path. The domain defines its versions. Core code imports no provider or diff type.
   Enforced by: `ck_item_kind`, `PracticeReviewModuleBoundaryTest#shouldKeepDomainAndProviderTypesOutOfCoreProducts` and `PracticesIntegrationBoundaryTest#shouldReachIntegrationItemsOnlyThroughNeutralPorts`.
6. **A review pins what it measures.** A review has a kind (ITEM or SCAN) and an origin (EVENT, REQUEST, SCHEDULE or BACKFILL). It pins the item version and each practice version with its method. Its membership records each practice and item pair. A membership state is not an outcome. Observations outlive runtime jobs.
   Enforced by: the trigger `result_insert` and `PracticeReviewModuleBoundaryTest#shouldKeepProductProofIndependentOfRetainedJobs`.
7. **An observation has exactly one outcome:** `MET`, `NOT_MET`, `DOES_NOT_APPLY` or `COULD_NOT_DETERMINE`. Only Met and Not met are decided. The [outcome contract](../contributor/practice-feedback-language.mdx#observation-outcomes) states the evidence that each one needs.
   Enforced by: `ck_result_outcome`, `ck_result_inapplicability`, `ck_result_open_questions` and `ResultAdmissionIntegrationTest#shouldAdmitTheOutcomeWithItsRequiredProblemShape`.
8. **Only Not met has problems and severity.** A Not met observation has one or more problems, each with a severity, citations and a claim basis. The database copies the worst severity to the observation. Other outcomes have neither.
   Enforced by: the constraint trigger `result_children` and `PracticeV1ConstraintDatabaseTest#shouldEnforceCompleteChildrenAndRestoreTheSeverityCacheOnRollback`.
9. **A failure is never an observation.** A capture failure, a failed read, a timeout, a spent budget or a script error records no observation. A refused candidate records none and never becomes Met. ADR 0055 and ADR 0064 own the candidate and evidence contract.
   Enforced by: `ResultAdmissionIntegrationTest#shouldRecordCaptureFailureWithoutCreatingAResultForAnyClaimedOutcome` and `#shouldWithholdAnOutcomeWhoseProblemShapeDoesNotMatch`.
10. **One current claim exists for each practice, item and developer.** A null developer is one key. The newest claim in review order ends the holder as `REPLACED`. An older claim that arrives late ends at once as `OUTRANKED`. Observation facts never change, except the end, the severity cache and a move from an unclaimed account to its owner.
    Enforced by: `uk_result_current`, the trigger `result_facts`, `ResultAccountAbsorptionIntegrationTest`, `ResultAdmissionIntegrationTest#olderLateAdmissionIsEndedOutrankedWithoutReplacingTheNewerClaim` and `PracticeV1ConstraintDatabaseTest#shouldKeepNobodyInTheCurrentClaimUniquenessKey`.
11. **An observation is current while its sources keep their fingerprints.** It records the [source fingerprint](../contributor/practice-review-glossary.mdx#review-terms) of every source that its session could read. If one changes, `ResultCurrentness` ends it as `WORK_CHANGED`. If the item is gone, it ends as `REMOVED`. With no recorded fingerprint it is unverifiable and does not end. A scan observation reads its frozen scope. The item version stays the capture pin and the delivery fence.
    Enforced by: `SourceFingerprintTest`, `ResultAdmissionIntegrationTest#shouldEndCurrentResultsWhenAnScmChangeEventIsRecordedWithoutEndingLaterResultsOnReplay` and `#shouldRecordAnUnverifiableStartWithoutCallingTheWorkChanged`.
12. **In 1.0, nothing proves a repair.** No removed file, mark, reuse or missed read proves that a problem is gone. The end reason `REPAIRED` has no writer, so it goes from `ResultEndReason` and `ck_result_end_reason`.
    Decided, not shipped: no pull request deletes it yet.
13. **A mark never ends an observation.** An admin marks an observation Incorrect or Accepted with a reason and can remove the mark. A marked observation keeps its claim, and no older one comes back. Incorrect stops new feedback and reuse. Accepted only removes it from open-problem lists.
    Enforced by: `ResultMarkServiceIntegrationTest#incorrectMarkAndRemovalDoNotChangeCurrentOccupancy`, `ResultAdmissionIntegrationTest#markedCurrentClaimStillOccupiesUntilANewerAdmissionReplacesIt` and `RequestedReviewReuseIntegrationTest#shouldMeasureAgainWhenSomeoneMarkedTheResultIncorrect`.
14. **Reuse needs the same inputs.** Only a scan and a requested item review reuse a current observation. Both need the same practice version, model digest and epoch, and complete trusted coverage. A scan also needs the same item version. A requested review needs the same readable fingerprints. Migrated history is never reused.
    Enforced by: `RequestedReviewReuseIntegrationTest`, `ReviewScanReuseTrustTest` and the trigger `review_item_write`.
15. **Standing counts the newest live decision.** For each practice, item and developer, standing reads the newest observation of an EVENT or SCHEDULE review. An observation that `WORK_CHANGED` ended counts until a newer live one replaces it. `REMOVED` ends the chain. A requested or backfilled review neither counts nor hides the live one. Hephaestus reads only observations with current proof.
    Enforced by: `PracticeStandingServiceTest`, for example `#shouldKeepTheLiveStandingWhenAWorkChangeStartedNoReviewOfThePractice` and `#shouldSkipAnOutrankedResultBetweenAWorkChangeAndARequest`.
16. **Feedback is a separate record.** Each piece cites the exact observations and problems that support it. Preparation stores each copy before a provider write. A copy with unknown visibility stays Unconfirmed and never allows an automatic repeat write. A practice-page delivery is the developer's first authenticated read. Slack and Outline items get no feedback on the work.
    Enforced by: `AccountErasureIntegrationTest#shouldPreserveUnconfirmedCopyCustodyUntilExternalRemovalIsConfirmed` and `PracticePageFeedbackLifecycleIntegrationTest#shouldRecordFirstReadOnTheParentWithoutCreatingAPhysicalCardCopy`. No test checks the Slack and Outline copy capabilities.
17. **People are accounts.** The developer of an observation is an account. [Workspace context](../contributor/workspace-context.mdx) owns how roster sync, a claim and an absorption create and join accounts. Account erasure removes affected proof and feedback before the membership.
    Enforced by: `PeopleRegistryIntegrationTest#shouldPreserveDeliveredReceiptsAndRerankClaimsWhenUnclaimedAttributionIsAbsorbed` and `AccountErasureIntegrationTest`.
18. **A scan pins a monitored default-branch inventory.** One scan for each workspace can be active. A file that cannot supply scan text stays in the inventory with an exclusion reason. An incomplete or suspect listing removes nothing.
    Enforced by: `uk_review_scan_active_workspace`, `ScanServiceTest#rejectsAnIncompleteListingWithoutRecordingInventory` and `#shouldKeepIneligibleFilesInTheInventoryAndRecordExclusionsWithoutAssignments`. No test names the suspect-listing guard.
19. **When a review runs, stages, seals and composes** is the lifecycle of ADR 0086. Where it runs is ADR 0081.

## What changed, and why

- **The outcome names are the shipped names.** ADR 0050 wrote `NOT_APPLICABLE` and `UNDETERMINED`. The [product vocabulary](../contributor/practice-feedback-language.mdx#observations) retires both. The meaning is the same.
- **The definition fields are the shipped fields.** `signals`, `evidenceRequirements`, `reviewWhen`, `subject` and `precondition` became `reviewOn`, `reads`, `about` and `appliesWhen`. The rule of ADR 0050 stays: scheduling is outside the judgment digest.
- **Currentness follows source fingerprints, not the item version** ([ADR 0069 § Freshness by source fingerprints](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0069-practices-run-when-ready-and-stay-current-by-their-sources.md#freshness-by-source-fingerprints)). A description edit no longer ends a diff observation, and a comment no longer leaves a stale one current.
- **Dependency-based scan reuse is dropped.** ADR 0056 described it as a future contract. Nothing calls it. The update of ADR 0062 keeps the full input digest out of the 1.0 release. Decision 14 keeps reuse at equal inputs.
- **Standing has the rule of ADR 0065 under new names.** `liveRunOf` is now `PracticeStandingService.liveRunsAt` and `Claim.liveRunAt`. Hephaestus reads only current proof, as the update of ADR 0065 corrected.

## Consequences

- Good: each outcome is one fact. No reader reverses absence, or reads a failure as a finding about the work.
- Good: the database refuses an invalid outcome, problem set, claim or changed fact, whatever the writer.
- Good: a push that no practice reviews again keeps the item in standing.
- Bad: standing can count a decision about an earlier version of the work.
- Bad: an observation with no recorded fingerprint stays current and unverifiable until a newer review replaces it.
- Bad: no observation ends as repaired. An open-problem list shrinks only through a new review, an end or an Accepted mark.
- Bad: reuse needs the same model digest. After a model change, a scan or a requested review measures every practice again.

## Confirmation

Each decision names its test or database constraint. Decision 12 is not shipped yet.
The missing-fact case of decision 4, the Slack and Outline capabilities of decision 16 and the suspect guard of decision 18 have no named test.

## Revisit trigger

- Independently reviewed evaluation cases show a distinction that the four outcomes cannot express. Do not add an outcome only to encode delivery.
- A practice must lose standing at a work change, for example a practice about the current state of a branch.
- A shipped domain needs other person terms or citation coordinates, or measured scan size needs another storage design.
- The host records a complete dependency set for each session. Then reuse across changed inputs can be proposed.

## Sources

- W3C, [Evaluation and Report Language (EARL) 1.0 Schema](https://www.w3.org/TR/EARL10-Schema/), Working Group Note, 2017. Its outcomes separate two cases. One is "the test is not applicable to the subject". The other is "it is unclear if the subject passed or failed". This supports two more outcomes beside Met and Not met (decision 7).
- OASIS, [SARIF 2.1.0](https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/sarif-v2.1.0-errata01-os-complete.html) (§ 3.27.9 and § 3.27.10) defines `open` as follows. `open` means "insufficient information to decide whether a problem exists". When `kind` is not `fail`, `level` "SHALL have the value none". So only Not met has a severity (decision 8).

## Already priced and declined

- [ADR 0050](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0050-one-practice-standard-one-outcome.md#considered-options): the presence and desirability matrix, Met and Not met only, and a nullable conformance with a separate status.
- [ADR 0050](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0050-one-practice-standard-one-outcome.md#decision): criteria split into model-authored rubrics, and old positive labels read as full conformance.
- [ADR 0056](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0056-one-practice-model-for-items-and-scans.md#considered-options): provider-specific records, a parallel scan model, and a generic graph for future domains.
- [ADR 0065](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0065-standing-counts-the-newest-observation-of-each-item.md#considered-options): a chain that a work change ends, and every practice on every push.
- [ADR 0069 § Freshness](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0069-practices-run-when-ready-and-stay-current-by-their-sources.md#freshness): version equality, a map from version parts, one verdict per version, and shared-brief fingerprints.
- [ADR 0022](0022-observation-presence-assessment-and-schema-cleanup.md#2-the-reaction-anchors-on-feedback-only): an open verb or event log for reactions.
- [ADR 0021](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0021-observations-feedback-synthesis-seam.md#rejected-alternatives) and [ADR 0029](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0029-measurement-intervention-seam-and-channel-levels.md#alternatives-considered): advice stored on an observation, and every observation rendered as feedback.

## Update — 2026-11-16: standing skips observations sealed in feedback mode Off

[ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) decision 6 changes decision 15.
The user docs say that feedback mode Off sends no feedback to practice pages, but standing counted observations of practices in Off.

- Each review practice records its effective feedback mode when the review seals.
- An observation sealed in Off neither counts nor hides the live one, as for a requested or backfilled review.
- A later change of the mode does not change the classification of an earlier observation. An observation sealed in Off never counts, and a live one stays live.
- The claim rules of decision 10 do not change.

## Update — 2026-11-30: each setup lineage holds its own current claim

[ADR 0167](0167-a-project-has-one-reviews-workflow.md) lets a review setup review the same work as a review without a setup.
With one claim per pair, each of them ended the other's observations, so a setup review made today's scan read as stale.
Decision 10 now has one current claim for each practice, item, developer and setup lineage.

- A lineage is the reviews of one setup, or the reviews of no setup ([glossary](../contributor/practice-review-glossary.mdx#review-terms)). A review keeps its lineage after its setup is deleted.
- `REPLACED` and `OUTRANKED` apply inside one lineage. A work change or a removal still ends every lineage's claim.
- Deleting a setup ends its lineage's open claims as `SETUP_REMOVED`.
- Standing, the practice page and the admin lists read the no-setup lineage only.

Enforced by: `uk_result_current` on the four columns, the triggers `result_lineage` and `review_setup_ends_lineage`, `LineageCurrentResultsIntegrationTest`, `StoredTransitionQualificationTest` and `StoredRefusalDatabaseTest`.

## Update — 2026-12-23: a migration test goes with the upgrade floor

`LineageCurrentResultsMigrationTest` was removed with the upgrade floor of 1.0.0-rc.31.
Its checks of the current triggers are now in `StoredTransitionQualificationTest` and `StoredRefusalDatabaseTest`. No other decision or confirmation changes.
