# ADR 0203: A review is one workflow file, and the server refuses only rights, identity, shape and false quotes

**Status:** Accepted
**Date:** 2026-12-28
**Authors:** Hephaestus maintainers

**Supersedes:** [ADR 0055](0055-practice-scripts-use-one-result-contract.md)

**Amends:** [ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md) (decisions 3, 8, 9 and 10)

**Builds on:** [ADR 0064](0064-one-evidence-contract-for-every-producer.md), [ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md)

## Context

A practice script returned one candidate result for one developer.
The host kept rules about how much a script must read and which calls it must make before a result counted.
A thread with several people, or one check for several practices, did not fit that contract.
The rules refused correct results, and a reader still could not see how a result came about.

## Decision drivers

- An author can write each review that ordinary code and agents can do.
- A person can follow each quote to the work, and to the call that gave it.
- Protection of people stays: workspaces, consent, No AI, erasure, and no credential in a program.
- A review that stops does not pay again for an answer that it has.

## Considered options

1. **Keep one result for each script and add exceptions.** A review of a thread then needs one run for each person, and each run reads the same work again.
2. **Refuse a result until a server rule proves that enough work was read.** A rule cannot tell which part of the work matters. It refuses good results and does not find wrong ones.
3. **One workflow format for the review and its practices, few refusals, and facts beside each result (chosen).**

## Decision

1. **The review is a workflow.** `review.ts` calls the workflow of each practice, and `save` stores the results. A practice without its own workflow uses `default.ts`. Each review keeps the workflow files that it started with.
2. **A workflow returns one or more results.** A result names its practice and its person, or the work as a whole. When several people hold the role of the practice, a result without a person is refused.
3. **The server makes the list of people.** `review_person` holds who can get a result in this review, and in which role. A workflow cannot add a person.
4. **The server refuses a result only for rights, identity, shape or a quote that is not in the captured work.** A required source that was not captured stops the practice before it starts. A new refusal needs a harm that happened.
5. **Facts explain a result and decide nothing.** They tell what was read, which agents failed, and what was not captured. No outcome and no refusal uses them.
6. **A saved practice stands.** `save` stores the results of a practice in one transaction. There is no staged candidate. A later failure or deadline does not remove a saved result. A practice that gives no result ends with its reason, and the other practices go on.
7. **The journal is the only state of a running workflow.** The key of a call is made from its parent, its complete request, and the number of equal requests before it. After a restart, the file runs again from the top, and an answered call returns its stored answer. Clocks, timers and random values are not available to a workflow.
8. **The program has no credential, no network and no file access.** It asks the host. The agents use the tools of the runtime in the sandbox of the review.

The [author guide](../contributor/write-a-workflow.mdx) and the [pipeline guide](../contributor/practice-review-pipeline.mdx) own the detail.

## Consequences

- Good: one workflow can review several practices and several people.
- Good: a lost sandbox costs only the calls that had no answer.
- Good: a reader can open the call, the prompt and the answer behind a quote.
- Bad: a workflow can read too little and still give a result. The facts show it, but only to a person who looks.
- Bad: the journal holds words of several people. A person does not see the calls of a review that is also about others, and an erasure of one person removes the shared calls.
- Bad: when the next call depends on which parallel call ended first, a restart can ask a different question and pay for it.

## Confirmation

- Decisions 1, 2, 5, 6 and 7: `docker/agents/practice-scripts/review.test.ts`.
- Decisions 2 and 6 on the server: `ResultAdmissionIntegrationTest#shouldSaveBothAuthorsOfTwoPracticesOnOneThreadAndReadEachAuthorsOwnAnswers` and `ReviewJobPolicyIntegrationTest#shouldKeepSavedPracticesThroughAnOutageAndWithholdTheRestPastItsWindow`.
- Decision 3: `ResultAdmissionIntegrationTest#shouldExportOnlyOnePersonsResultsAndEraseTheirSharedJournalAndCopyWithoutDeletingOtherAuthors`.
- Decision 8: `scripts/sandbox-security.ts` runs a workflow and hostile tool calls in the shipped image.
- Not enforced: that a new refusal has a reason under decision 4. Code review catches it.

## Revisit trigger

- People report wrong results of one kind, and the facts show no cause.
- A workspace needs a review that must wait for an event outside the captured work.

## Sources

- [Temporal: Workflow Definition](https://docs.temporal.io/workflow-definition): a workflow that is replayed must make the same calls in the same order, so clocks and random values stay out of it. We differ in one point. Temporal matches a call by its position and refuses a changed order. We match it by its request, so a call with a new request runs again.

## Already priced and declined

From [ADR 0055](0055-practice-scripts-use-one-result-contract.md):

- A function that returns leads only: the server then has to turn leads into results.
- The built-in script in place of an invalid one: the author never sees the failure.
- A model credential for the program: the program could send it away.
