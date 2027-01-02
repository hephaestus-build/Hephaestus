# ADR 0083: Each purpose uses one governed model within the member's AI choice, and every model call is counted

**Status:** Accepted
**Date:** 2026-11-10
**Authors:** Felix T.J. Dietrich
**Amended by:** [ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md)
**Partly replaced by:** [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) (decisions 5 and 9–11)

**Supersedes:** [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md)

**Builds on:** [ADR 0079](0079-one-agent-system.md), [ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md), [ADR 0070](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0070-1-0-is-a-cutover-release.md)

**Relates to:** [ADR 0046](0046-heph-follows-its-model-not-a-workspace-switch.md), [ADR 0055](0055-practice-scripts-use-one-result-contract.md), [ADR 0027](0027-dialog-lifetime-and-where-a-write-outcome-lands.md)

## Context

ADR 0026 decided how a workspace gets a model and how Hephaestus counts what the model costs.
It then collected six updates and two banners.
Its section on the runtime boundary still named workers after its last update moved the keys to the server.
Main has a protocol that the ADR does not list, and 1.0 removes the models for practice scripts.

This ADR states model access at 1.0 as rules.
[Practice review runtime § Model calls](../contributor/practice-review-runtime.mdx#model-calls) owns the steps of a call.
The admin guide owns the budget arithmetic and the price fields.

1.0 is a cutover ([ADR 0070](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0070-1-0-is-a-cutover-release.md)).
A rule that main does not satisfy yet says "1.0 target" and names the pull request that delivers it.

## Decision drivers

- The object that an admin configures decides the behavior. A purpose has one model and no implicit fan-out.
- Ownership follows the blast radius. Who edits a base URL or a price can redirect a key or move a cap.
- A developer's AI choice is a ceiling. No admin change widens it.
- Two parties' money never mixes. An exhausted host budget does not stop work that a workspace pays for.
- A cap holds while a run is in flight, not only when the run starts.
- A table boundary or a database CHECK is better than a WHERE clause that someone must remember.

## Considered options

1. **Keep named execution profiles (`agent_config`), and fix the fan-out.** This is the smallest change. The key, base URL and price stay with the workspace, and two objects hold one fact.
2. **One catalog table with a nullable `workspace_id`.** This has fewer tables. One forgotten predicate leaks instance keys, and the schema hides the blast radius.
3. **Two catalogs in separate tables, and one binding row for each purpose and tier (chosen).**
4. **A cap only at submission and claim.** This is the simplest gate. One admitted run can then spend without limit.
5. **An AI choice for each workspace membership.** It asks the same question in each workspace. Who operates a model does not change from workspace to workspace.

## Decision

1. **Two catalogs, two tables.** The instance catalog (`llm_connection`, `llm_model`, prices, grants) is global, and only instance admins edit it. A workspace catalog (`workspace_llm_connection`, `workspace_llm_model`) is workspace-scoped. A workspace admin adds to it only while the instance setting allows it.
   Enforced by: `DataIsolationArchitectureTest`, `LlmModelResolverTest#shouldRefuseABindingToAWorkspaceModelOfAnotherWorkspace` and `WorkspaceLlmConnectionControllerIntegrationTest#creatingAConnectionIsForbiddenWhenTheInstanceHasDisabledWorkspaceByoConnections`.
2. **Only the owning scope sets a base URL, a key and a price.** The API never returns a stored key. It shows `hasApiKey` and the last four characters. One egress policy checks each base URL. The check runs when an admin saves or tests the connection, and before each call. The runtime has no list of its own. It follows no redirect.
   Enforced by: `apiKeyIsNeverExposedInAnyResponse` in both connection controller tests, `EgressPolicyTest`, `RuntimePaymentsTest#shouldSendNothingToAnAddressThatThePolicyRefuses` and `runtime/test/models.test.ts`.
3. **One resolver decides availability.** `LlmModelResolver` alone decides if a model can serve. The model and its connection must be enabled, and the protocol supported. The model is the workspace's own, public, or granted.
   Enforced by: `LlmModelResolverTest` and `WorkspaceLlmModelControllerIntegrationTest#availableModelsHidesAGrantedInstanceModelNotGrantedToThisWorkspace`.
4. **A protocol is a wire shape, not a vendor.** 1.0 has one chat protocol: `openai-completions`. The server gives the runtime the complete address, the model name and one credential header. Workflow code sets none of them.
   Enforced by: `ck_llm_connection_api_protocol` in the baseline, and `RuntimePaymentsTest#shouldGiveTheAddressAndTheKeyOnceAndStoreNeither` and `#shouldNameTheHeaderOfAnApiKeyAndSendNoKeyForAConnectionWithoutOne`.
5. **A model serves only after its cost is declared.** A model starts disabled. It activates only when its connection is active and its price is `PRICED` or `NO_CHARGE` (**No metered API cost**). An enabled model cannot become unpriced. A bound model cannot be deleted.
   Replaced by [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md).
   Enforced by: `LlmModelServiceTest#refusesToCreateAModelThatIsAlreadyActive`, `#metadataUpdateRevalidatesAnEnabledModel`, `#enabledModelCannotBeRepricedToUnpricedAndExistingPriceStaysOpen` and `#deletingAModelStillBoundToAModelAssignmentIsRejected`.
6. **Two purposes.** `PRACTICE_REVIEW` serves pull-request, issue and conversation reviews. `MENTOR` serves conversations with Hephaestus. Both need a chat model. A need for another model is a new purpose value, not a schema change.
   [#4075](https://github.com/hephaestus-build/Hephaestus/pull/4075) removed `PRACTICE_DECISION`, `PRACTICE_EMBEDDING` and `PRACTICE_RERANKING` and their protocols, because a stored practice script calls no model directly ([ADR 0055](0055-practice-scripts-use-one-result-contract.md), update of 2026-11-10).
   `ModelAssignmentServiceTest#upsertBindsAModelThatIsAvailable` checks an available model.
7. **One binding names one model.** A `workspace_model_assignment` row binds one purpose and tier of a workspace to exactly one catalog model. No row, or a disabled row, turns the purpose off for that tier. Nothing fans out, and nothing falls back to another model.
   Enforced by: `uk_workspace_model_assignment_purpose_tier`, `ck_workspace_model_assignment_single_model` and `sfk_workspace_model_assignment_workspace_model_scope` in the baseline, and `ModelAssignmentServiceTest#upsertRejectsWhenNotExactlyOneModelIsProvided`.
8. **Conversations follow their model.** Hephaestus answers where a `MENTOR` binding is ready, as [ADR 0046](0046-heph-follows-its-model-not-a-workspace-switch.md) decides.
9. **The tier comes from one declared fact.** An admin declares **Operated by** for each model. "Your organization" gives `IN_HOUSE`, and "A provider" gives `CLOUD`. Without a declaration, a model is `UNDECLARED` and outside every ceiling. Hephaestus never infers the tier from a name or a URL. A tier row holds only a model of that tier.
   Replaced by [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md).
   Enforced by: `DataHandlingFactsTest`, `ModelAssignmentServiceTest#upsertRejectsAModelWhoseDeclaredTierDiffersFromTheSlot` and `LlmModelResolverTest#shouldRefuseAStricterModelInALooserSlotBecauseTheSlotRuleIsExact`.
10. **The AI choice is a ceiling on the account.** A member chooses `NO_AI`, `IN_HOUSE_ONLY` or `CLOUD` once, for every workspace on the instance. A workspace serves the loosest ready binding within the ceiling, never a looser one. `NO_AI` gets no model. The `UNDECLARED` row serves only members who have not chosen, where the choice is optional. A developer without a resolved account has not chosen.
    Replaced by [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md).
    Enforced by: `ck_account_ai_choice`, and `MemberAiRoutingAdapterTest#shouldPickTheLoosestBindingWithinTheChosenCeiling`, `#shouldNotFallBackToALooserOrUndeclaredBinding` and `#shouldNeverResolveAModelWhenMemberChoosesNoAi`.
11. **The ceiling is checked on each model request.** A model whose declaration loosened stops serving until an admin assigns it again. A new or removed model never asks members again. A change to what a tier means ships with a migration that clears the saved choices.
    Replaced by [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md).
    Enforced by: `MemberAiRoutingAdapterTest#shouldAllowAModelWithinTheCeilingAndRejectOneThatLoosenedAfterTheChoice`. The migration rule is not enforced.
12. **Admission freezes the price.** The admitted work keeps the model's declared rate for each token class (`LlmPriceSnapshot`). A new price adds a price row and never changes a recorded cost. Hephaestus never scrapes a price, never estimates tokens, and never counts a missing price as zero. [AI providers § Pricing a model](../admin/ai-providers.mdx#4-pricing-a-model) owns the rate fields.
    Enforced by: `LlmUsageLedgerIntegrationTest#recordAppendsOneLedgerRowUsingTheAdmissionPriceSnapshot`, `LlmModelServiceTest#repricingClosesThePriorOpenRowAndInsertsANewOne` and `LlmPriceSnapshotTest#anUnpricedModelYieldsNoCostAtAllRatherThanAZero`.
13. **One ledger row for each model call.** `llm_usage_event` is the one ledger. The server writes the row of a call, with its run, before the call, and completes it after. An open row is unverifiable and is never billed as zero ([ADR 0079](0079-one-agent-system.md) § Usage).
    The server records each call separately, even when one attempt makes several calls.
    Enforced by: `LlmUsageLedgerIntegrationTest#shouldWriteOneRowForEachCallOfAnAttempt` and `RuntimePaymentsTest#shouldNotOpenAnotherPaidCallOnReplayOrConflict`.
14. **Two purses, never summed.** The shared-model budget caps a workspace's spend on instance models. The provider cap caps its spend on its own connections. Each cap pauses only the work that its purse funds. Spend with an unknown purse counts against both.
    Enforced by: `LlmUsageLedgerIntegrationTest#workspaceFundedSpendNeverCountsTowardTheInstanceBudget`, `LlmBudgetServiceTest#oneBlockedPurseLeavesTheOtherAlone` and `#unknownFundingSourceIsFailSafe`.
15. **A cap that cannot be verified pauses.** A capped purse pauses when its month is exhausted or unverifiable. An uncapped purse never pauses. No setting changes this.
    Enforced by: `LlmBudgetServiceTest#theInstancePurseIsBlockedOnlyWhenExhaustedOrUnverifiable` and `#theWorkspaceFundedPurseIsBlockedOnlyWhenExhaustedOrUnverifiable`.
16. **Three gates.** Submission and claim check the budget. A review over the cap waits. At each blocked claim, the server checks the time since submission. If more than 7 days have passed, the server cancels the job.
    The reservation of each call is the third gate. It holds the upper bound of the call against the purse that pays. It locks that budget first. The open row of the call is the reservation.
    A capped purse refuses a call without an upper bound.
    [LLM cost vocabulary](../contributor/llm-cost-vocabulary.mdx) owns the rules of the hold, and [Workspace budgets and alerting](../admin/ai-providers.mdx#workspace-budgets-and-alerting) tells an admin about them.
    Enforced by: `LlmUsageLedgerIntegrationTest#submitIsBlockedForAnExhaustedWorkspace` and `WorkspacePurseHoldIntegrationTest`.
17. **Model calls share the places of a pool, with a fair share for each workspace.** [Practice review runtime § Call pools](../contributor/practice-review-runtime.mdx#call-pools) gives the limits.
    Enforced by: `WorkspacePurseHoldIntegrationTest#shouldRotateWorkspacesAndRunsEvenWhenAWideReviewRetriesFirst` and `RuntimePaymentsTest#shouldLeaveTwoOfEightPlacesForConversationsAndRespectALowerLimitImmediately`.
18. **The server keeps each provider key, and gives it for one call.** The answer `send` to a dispatch carries the address, the model and the key, after every check. A repeated dispatch gets no key. The runtime uses the answer for that request and never stores it. No deployment secret names a provider.
    Enforced by: `RuntimePaymentsTest#shouldGiveTheAddressAndTheKeyOnceAndStoreNeither`, and the engine tests in `runtime/test/workers.ts`. They search the stored state and the output of the engine for a planted key.

## What changed, and why

- **One chat protocol and two purposes.** ADR 0026 listed five protocols and five purposes. The runtime sends only Chat Completions, so 1.0 offers no other chat protocol. The script purposes and their protocols lost their only caller when stored scripts stopped calling models ([ADR 0055](0055-practice-scripts-use-one-result-contract.md)).
- **The server resolves keys and admits work.** ADR 0026 § Current runtime boundary named workers. 1.0 has no worker ([ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md)).
- **One usage row for each call** replaces the ledger write at the end of an attempt. No reaper bills a lost turn ([ADR 0079](0079-one-agent-system.md) § Usage).
- **Each call reserves its upper bound.** This reverses two records. ADR 0006 declined a hard reservation, and ADR 0026 declined a reservation for each call.
  Calls that started together all read the same headroom, so together they could pass a cap.
  We accept the costs that those records named: a lock for each budget, and refusals near a cap.
- **The runtime sends the call.** A proxy in the server carried each request before. The server now permits one request and records its result ([model calls](../contributor/practice-review-runtime.mdx#model-calls)).

## Consequences

- Good: a workspace admin never sees or redirects an instance key. A workspace query cannot select one.
- Good: a new price never changes the cost of work that was already admitted.
- Good: a member's choice holds in every workspace, and no admin change widens it.
- Good: an exhausted purse never stops work that the other purse funds.
- Bad: each catalog field exists twice. The resolver absorbs the reads, but the write paths stay doubled.
- Bad: one model for each purpose and tier. A cheaper model for issue reviews needs a new purpose.
- Bad: calls in flight can pass a cap if an admin lowers the cap. They can also pass it if a provider ignores the output limit or adds tokens.
- Bad: the key of a provider travels from the server to the runtime for each call. The [threat model](../admin/threat-model.mdx) tells an operator what protects that path.
- Bad: a call without a usage report counts at its upper bound. The provider invoice can then be lower than the ledger.
- Bad: one call without a price and without an upper bound pauses a capped purse until the next month.
- Bad: a member whose ceiling has no ready binding gets no reviews and no answers in that workspace.

## Confirmation

Each rule above names its test or database constraint.
The migration rule of decision 11 is not enforced. Review of a change to `DataHandlingTier` catches it.

## Revisit trigger

- A third purse appears, for example a team budget. "Never summed" must then cover more than two purses.
- A purpose needs more than one model, for example a fallback chain. Then `uk_workspace_model_assignment_purpose_tier` must change.
- A provider protocol cannot be pinned to one path, one credential header and a usage block.

## Sources

- OWASP, [SSRF Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html): "Deny-lists are bypass-prone. Prefer allow-lists." It also says "Disable the support for the following of the redirection". This is why only the owning admin sets a base URL, and the runtime follows no redirect (decision 2).
- Anthropic, [Prompt caching](https://platform.claude.com/docs/en/build-with-claude/prompt-caching): `input_tokens` counts only tokens "after the last cache breakpoint". Cache reads and writes have their own prices. So a price is a rate for each token class, never one input rate (decision 12).
- OpenAI, [Create chat completion](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create): `include_usage` adds a final chunk that "shows the token usage statistics for the entire request". `service_tier` "Specifies the processing type used for serving the request." So the server alone decides the fields of a request that change its price (decision 4).

## Already priced and declined

Each line links the section that priced the option.

- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#considered-options): keep `agent_config` and fix the fan-out.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#considered-options): one catalog table with a nullable `workspace_id`.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#considered-options): a cap only at submission and claim.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#decision): cancel queued work over the cap, and a hold with no limit.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#decision): a `WARN`/`BLOCK` setting for usage without a price.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md) (amendment of 2026-09-22): an AI choice for each membership, and a narrow-only override for each workspace.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md) (second amendment of 2026-09-22): tiers that split providers by retention (`kept_after_reply`).
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#update--2026-11-06-running-work-shares-one-headroom): a reservation for each call.
- [ADR 0026](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md#update--2026-11-03-no-per-location-limit-on-running-reviews): an operator limit on running reviews for each location.
- [ADR 0006](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0006-llm-proxy-on-coordinator-trust-model.md#considered-and-rejected-for-this-update): keys in worker or sandbox configuration, and a catch-all provider proxy.
- [ADR 0006](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0006-llm-proxy-on-coordinator-trust-model.md#considered-and-rejected-for-this-update): a price lookup at completion, and a dollar cost from the provider.
- [ADR 0006](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0006-llm-proxy-on-coordinator-trust-model.md#considered-and-rejected-for-this-update): Azure-specific protocol and `api-version` columns.
- [ADR 0006](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0006-llm-proxy-on-coordinator-trust-model.md#considered-and-rejected-for-this-update): an accounting outbox, a hard reservation, and accounting in an external gateway.
