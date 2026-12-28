# ADR 0172: An admin's MCP client reads how Hephaestus performs in aggregate, and explains one review only with consent

**Status:** Accepted
**Accepted by:** a coordinator decision of 2026-12-09.
**Date:** 2026-11-30
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) (§ Data contract: "No tool returns … any count of results, outcomes or feedback"; its revisit trigger "Admins ask to read outcomes or feedback from a client")

**Amended by:** the [amendment of 2026-12-07](#amendment-of-2026-12-07-the-insights-keep-adr-0125s-limits) (accepted, Felix 2026-12-07, voice): the insights keep ADR 0125's limits.

**Builds on:** [ADR 0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md) (one scope for each tool, and a consent page that narrows the scopes), [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (trial output follows each person's AI choice)

## Context

A workspace admin asks an MCP client three questions: how is Hephaestus doing for us, what is it finding, and what is wrong.
The workspace MCP endpoint cannot answer them:

- It has no tool for the queue, throughput, the oldest wait, stage timing, results by practice, or feedback by state, reason or destination.
  The workspace console already computes each of these: `ReviewOverviewController` (`/overview`, `/timing`, `/queue`) and `FeedbackReviewController` (`/feedback/reasons`, `/feedback/locations`).
- On 2026-11-30, production claimed no review for about three hours.
  Through the endpoint, an admin's client saw only that every review on the pages it read was `QUEUED`.
  One read of `/queue` shows 761 waiting, the oldest since the day before, and none finished in the last hour.
- "Why did this pull request get no feedback?" needs each practice's result and the state of its feedback for one review.
  ADR 0110 § Data contract forbids any count of results, outcomes or feedback for a review, an item or a person.
  Its revisit trigger asks for a scoped, consented read and a new ADR when admins ask for it.
  They ask now.

The admin reads all of this in the web app today.
What is new is the recipient: the admin's client sends what it reads to the admin's model.

## Decision drivers

- **Parity.** A tool calls a handler of the HTTP API, with the same role and tenancy. A handler that the console does not call exists only where the shareable rules need it.
- **Aggregate first.** One call answers "how are we doing". Detail comes from the tool for one object.
- **Feedback earns trust or it is not sent** (AGENTS.md, rule 1). A tool never reports withheld feedback as missing evidence, and never turns a stop reason into a claim about someone's work.
- **Least data.** No count of results or feedback reduces to one review, or to one other person's work outside the accepted trade-off of decision 2. A read about one review needs consent, and no text from the work goes out.
- **Measured, never gated.** An eval of admin tasks reports what each tool change did. No pull request waits on it.

## Considered options

1. **No insight tools; admins use the web app.** It leaves the code-red finding open: an admin's agent cannot see an outage.
2. **Everything under `practices:read`, per review too.** Every existing grant gains the results of each person's work without consent. Rejected.
3. **A second endpoint for insights.** A second resource, consent and revocation path. Rejected for the reason ADR 0196 gives.
4. **The console's counts with small numbers suppressed.** The workspace total minus the shown practices, two calls around one finished review, a partial week, or one review with many practices each give one review's or one person's results. Rejected.
5. **Cells with at least 5 reviews and 3 people.** It suppressed every cell of the dogfood workspace, where one person authors almost every pull request, and, by estimate, many cells of a course team of 3 to 6 people, whose weekly reviews of one practice are often fewer than 5. Rejected as too strict: the insights would be empty where they are needed.
6. **Count only the work of people who chose Cloud.** It needs the AI choice in every count, and it leaves the subtraction and timing paths open. ADR 0110's trial rule already treats codes as outside the AI choice. Rejected for the cells of decision 2.
7. **A new scope for the counts.** Every connected admin approves again, and the insights wait for ADR 0196's guard, while the cells of decision 2 already keep one review's result and one other person's work out of reach. Rejected.
8. **Operational facts and shareable insights under `practices:read`, and the explanation of one review under its own consented scope (chosen).**

## Decision

Every tool follows the [conventions for MCP and WebMCP tools](../contributor/mcp-tools.mdx#conventions-for-mcp-and-webmcp-tools).

### Operational facts under `practices:read`

1\. **The queue and the timing are operational facts** of ADR 0110 § Data contract: ids, statuses, times, durations and counts of reviews and jobs. They hold no count of results or feedback.

| Tool                | Maps to                                            | Returns                                                                                                                                                                                                                                      |
| ------------------- | -------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `get_review_queue`  | `ReviewOverviewController.getPracticeReviewQueue`  | running, waiting and held-for-budget counts, the oldest wait, reviews finished in the last hour and day, and the rate per hour, as they stand now. The head of the queue as review id, job status, held for budget, item reference and since |
| `get_review_timing` | `ReviewOverviewController.getPracticeReviewTiming` | median and 90th percentile of each stage, and the share of each stage, over the last 7, 30 or 90 days; reviews waiting long, as they stand now; reviews finished after merge                                                                 |

- The queue head is what `list_reviews` already returns for those reviews. It leaves out `progress`: an attempt's ended practices stay private until the review's last attempt admits them ([ADR 0086](0086-a-practice-review-stages-seals-then-composes-and-each-stage-records-why-it-stops.md), which supersedes ADR 0063).
- `get_review_timing` leaves out `feedbackWithheldAsMerged`, which counts feedback. Withheld feedback by stop reason in `get_practice_insights` covers it, under the rules of decision 2.
- A stage time or a failed review is about Hephaestus's operation, never about anyone's work. Each description says so.

### Shareable practice insights under `practices:read`

2\. **A new data class, shareable practice insights**, joins ADR 0110 § Data contract. It counts results and feedback, and it holds these rules:

- **Cells of one practice and one closed week.** A cell is one practice in one week from Monday 00:00 UTC to the next. A result falls in the week of its `recorded_at`, and a feedback in the week of its `created_at`. The current week is never counted, so a cell does not change as reviews finish.
- **A cell about one other person, or one review, does not go out.** A cell is suppressed whole, its results and its feedback, in two cases:
  - all its attributed results come from one person, and that person is not the admin whose client reads it. Work attributed to nobody counts as no one, so a cell of one person's work beside work attributed to nobody is about that person;
  - all its results come from one review, unless that review attributes its item only to the reading admin.

  The people are the ones that each review attributes its item to, as model routing reads them. An admin's own work is never hidden from that admin.

- **Every number is a sum of published cells.** A practice's total, a week's total and the workspace total add only the cells that go out. Subtraction between two numbers, or between two calls, gives a sum of published cells, and no published cell holds one review alone.
- **Team reviews stay out.** A result or a feedback of a review with the team audience never counts. The tool binds no readable team, so `BoardAudience.RESULT_READABLE` and `FEEDBACK_READABLE` leave every team review out, as `RESULT` and `FEEDBACK` do. The console's overview is different: it counts a team's results and feedback for staff, who read the team's reviews ([ADR 0167](0167-a-project-has-one-reviews-workflow.md) decision 3).
- **No breakdown** by review, item, person, repository or team. Reason and state values are codes from the server's known lists; a code outside them goes out as `UNKNOWN`.
- **No filter.** The tool takes only the number of closed weeks. It accepts no practice, state, destination or reason filter, so no two filtered calls can be subtracted.
- **The accepted residue.** A closed cell can still change in three ways: a feedback's state changes (awaiting approval to delivered), a result is marked incorrect, or an erasure removes a person's results. Two calls can then show that one feedback or one result of a practice in a past week changed. They show no text, and an erasure is the person's own request.
- **The accepted trade-off.** A cell of two or more people can still let an admin who knows one of them infer the other. Where the admin is one of two people in a cell, the admin reads the other's results exactly. Hephaestus accepts it: the same admin reads these counts per practice in the console, and a stricter threshold leaves a small team with no insight. On the dogfood workspace on 2026-11-30, one person authored 97% of the pull requests, so a threshold of 3 people would have suppressed every cell, while this rule suppresses none for that person and nearly every one for another admin.

**Why no new scope.** ADR 0110's revisit trigger asks for a scoped, consented read of outcomes or feedback, because the admin's client sends what it reads to the admin's model.
Outcome and state codes are not a person's work: ADR 0110's trial rule sends a trial's outcome whatever the people's AI choice, and keeps only text from the work behind that choice (Update 2026-11-16). Since its update of 2026-12-23, a trial gives that text too; the insights here still give none.
What `practices:read` must not reach is one review's result or one other person's standing. A closed week holds every review of a practice in that week, no number can be narrowed by a filter or by the time of a call, and a cell about one other person or one review does not go out.
A new scope would make every connected admin approve again, and would hold the insights until ADR 0196's guard ships.

3\. **`get_practice_insights`** maps to a new `GET /practices/reviews/insights` on `ReviewOverviewController`. `PracticeInsightService` reads one new query in `ReviewOverviewRepository`, which counts results by practice, week and outcome, and feedback by practice, week, state, destination and stop reason, under the rules of decision 2. It takes `weeks` (1, 4 or 13 closed weeks; 4 by default) and returns:

- for each practice: results by outcome (met, not met, does not apply, could not determine), results marked incorrect, feedback by state, by destination, and withheld feedback by stop reason, and how many of its weeks were suppressed;
- the workspace total and each week's total, as sums of the published cells.

Each count's description says what it is not, in the review glossary's words. Each feedback state has one: `failed`, `rejected` and `unconfirmed` say what Hephaestus did with the feedback, never what the work lacks. Among them:

- `doesNotApply`: the practice's condition is absent from the work. It is not a failure and not a finding.
- `couldNotDetermine`: the practice ran and could not decide. It is not a finding about the work.
- `withheld`: feedback was produced and held back for the stop reason given beside it. It is never missing evidence.
- `suppressedWeeks`: weeks whose results come from one other person or one review. They are not weeks without reviews.

4\. **`get_review_health` names what an admin should act on.** It maps to a new `GET /practices/reviews/health` on `ReviewOverviewController`, which the workspace console reads too.
`ReviewHealthService` reads the sources in the table below. It stores nothing and adds no query of its own.
Each problem has a code, a severity, the counts that prove it, and the tool that drills down.
Every problem is about Hephaestus's operation or the workspace's configuration, never about anyone's work.

| Code                     | When                                                                                                                                                                  | Source                                             |
| ------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------- |
| `QUEUE_STALLED`          | reviews wait, none finished in the last hour, and the oldest wait is longer than 30 minutes and longer than the 90th percentile of the queue stage of the last 7 days | `ReviewQueueService`, `ReviewTimingService`        |
| `QUEUE_HELD_FOR_BUDGET`  | reviews are held for budget                                                                                                                                           | `ReviewQueueService`                               |
| `REVIEWS_OFF`            | no review of the named practices can start: practice reviews or both switches are off, or requested reviews are off and the practice names no review event            | `ReviewGate`                                       |
| `AUTOMATIC_REVIEWS_OFF`  | work activity starts no review of the named practices, which have a review event, but requested, scheduled and backfill reviews start                                 | `ReviewGate`                                       |
| `NO_MODEL`               | no review model is ready for work of nobody in particular, so no person's work has one either                                                                         | `ReviewModelBindings`                              |
| `UNOFFERED_CAPABILITIES` | a practice names an event or an About role that its item kind does not offer, or its item kind no longer exists                                                       | `ReviewGate`                                       |
| `UNCAPTURABLE_READS`     | a practice declares a source that the current source catalog cannot capture for its item kind, or a source contract version that Hephaestus no longer accepts         | `ReviewGate`                                       |
| `PRACTICE_UNDECIDED`     | over the last 4 closed weeks, a practice could not determine at least half of its published results                                                                   | `PracticeInsightService` (decision 2)              |
| `DELIVERY_PAUSED`        | feedback delivery is paused                                                                                                                                           | `FeedbackSettingsService` (`deliveryStatus`)       |
| `FEEDBACK_OFF`           | every practice in use has the effective feedback mode Off                                                                                                             | `PracticeService` (each practice's effective mode) |
| `NOTHING_IN_SCOPE`       | the review scope selects no repository or no person                                                                                                                   | `ReviewSettingsService` (`scopeSummary`)           |

Five codes tell an admin what stops the reviews of a practice: `REVIEWS_OFF`, `AUTOMATIC_REVIEWS_OFF`, `NO_MODEL`, `UNOFFERED_CAPABILITIES` and `UNCAPTURABLE_READS`.
Their evidence counts the practices that the problem stops and names the first 20 by slug.
`StoppedPractices` asks the gate and the model binding of review planning, and it states no rule of its own.
`UNOFFERED_CAPABILITIES` and `UNCAPTURABLE_READS` are about reviews of an item of the practice's kind. A scan of repository files can still select such a practice, and the report does not check the sources of a scan.
These codes count only a practice in use that Hephaestus reviews. A practice that people or nobody review is an admin's choice, not a problem.
A single practice with feedback mode Off is also a choice, and `list_practices` shows it.

A threshold is a constant in `ReviewHealthService`, not configuration.
A rule that needs a fact that no service computes, such as the runs of one practice that failed, waits for that fact. It does not add a store.

### Explaining one review needs its own scope

5\. **A new scope, `reviews:explain`.** It follows ADR 0196 decisions 20 and 21: the tool declares its scope, the guard compares it, and the consent page lists it with its own checkbox.
It implies no other scope, and no other scope implies it.
Its consent text says: "Read, for one review at a time, each practice's result and what became of its feedback." The consent text also says that these codes go out whatever each person's AI choice, as a trial's outcome does. When a client asks for every scope, the consent page leaves `reviews:explain` unselected.
**Order.** ADR 0196's guard changes every tool. If it has not shipped when `explain_review` is ready, the guard ships first in its own pull request, under ADR 0196, with its own panel. `explain_review` follows it.

6\. **`explain_review`** stands for `ReviewSummaryController.get` (`@McpToolFor`). It also reads `FeedbackReadService.list` with the review id, the service of `FeedbackReviewController.list`, which has the same role and tenancy.
It projects them to a new record, as every tool does: no `startedBy`, `person`, body preview or other text.

- For each practice: its status and reason code, and its result (met, not met, does not apply, could not determine).
- For each feedback of the review: its destination, state and stop reason code.
- It returns no claim, quote, citation, title or feedback body.
- **It follows the trial rule of ADR 0110 (Update 2026-11-16) for codes:** a result and a feedback state are codes, and they go out whatever the people's AI choice. No text from the work goes out, so the AI choice has nothing more to hold back.
- A practice status `WITHHELD` (practice readiness, ADR 0069) is not withheld feedback. The description says so.
- A hidden or unavailable review (`contentState`) returns no practices and no feedback, as `get_review` returns no practices.

7\. **`find_item`** resolves `owner/name#12` or `owner/name!12` to the item id that `list_reviews` takes (`itemId`, added by #5762). It maps to `ItemController.list`, which gains two filters, `repository` (the name with owner) and `number`. It parses no URL (ADR 0110 § Surfaces). It needs `practices:read`.

### Prompts

8\. **Two prompts, which the user chooses.** The endpoint declares the `prompts` capability.

- `weekly_health_check`: call `get_review_health`, then `get_review_queue`, `get_review_timing` and `get_practice_insights` for the last closed week against the 4 before it, and report what changed and what to act on.
- `why_no_feedback(item)`: call `find_item`, `list_reviews` for the item, then `explain_review`. If the client lacks `reviews:explain`, say which scope to approve. Say which practice did not apply, which could not decide, and which feedback was withheld and why, and never call one of them missing evidence. Where a practice status is `WITHHELD`, say that the practice was not ready, never that feedback was withheld.

### The eval

9\. **An admin-task eval informs; it never gates.** `scripts/mcp-eval.ts` runs 15 admin tasks against a workspace MCP endpoint with an admin's token, read-only.
For each task, it runs the shortest tool path, checks that the answer is in the results, and reports whether the task is answerable, the calls and the bytes.
With `--model`, a model also runs each task three times, and the script reports success, tool calls and tokens.
It runs by hand or on a schedule, against a local workspace or the dogfood workspace. No CI job runs it, and no pull request waits on it.
Each tool pull request reports its before and after numbers in its body.
Once a separate seeded eval exists, it gates tool-description changes: [ADR 0110 § Update — 2026-12-09](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md#update--2026-12-09-a-client-lists-drafts-and-puts-one-in-use).

### Surfaces

| Surface             | Decision                                                                                                                                                                                       |
| ------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Integrations        | Provider-neutral counts. `find_item` resolves GitHub and GitLab numbers only; Slack threads and Outline documents have no number, and a client finds their reviews with `list_reviews` filters |
| Runtime roles       | Server role only, as every MCP tool                                                                                                                                                            |
| Wire contract       | `GET /practices/reviews/health`, `GET /practices/reviews/insights` and the `ItemController.list` filters are OpenAPI operations, regenerated into both clients                                 |
| Schema              | None. One new read query                                                                                                                                                                       |
| Destinations        | No change. The tools read; they change no feedback on any destination                                                                                                                          |
| Reverse states      | Reads only. A grant's `reviews:explain` ends with the grant                                                                                                                                    |
| Both admin consoles | Workspace console: the consent page lists `reviews:explain`; the health problems may show in the review overview. Instance console: none                                                       |
| UI states           | The consent page's new scope row ships its stories                                                                                                                                             |
| Docs                | Admin guide `mcp-clients.mdx`: the scopes table, what the client reads. Contributor guide `mcp-tools.mdx`. Glossary: shareable practice insights, health problem                               |
| Release note        | One changeset for each tool pull request, in the admin's voice                                                                                                                                 |

## Consequences

- Good: one call shows an outage, a backlog or a practice that never decides, without a new store.
- Good: the console and the client read the same health problems from one service.
- Good: "why no feedback" has an answer, behind the admin's consent to `reviews:explain`, with no text from the work.
- Bad: every existing `practices:read` grant gains shareable insights without new consent. No number reduces to one review, or to one other person's work outside the accepted trade-off. The consent text and the admin guide, which say that `practices:read` never reads feedback, change with the first insight tool.
- Bad: the insights differ from the console's counts: they leave out the current week and the cells about one other person or one review. The description says so.
- Bad: in a cell of two people, an admin who knows one person's work can infer the other's, and an admin who is one of the two reads the other's exactly (decision 2, the accepted trade-off).
- Bad: one new query and one new handler, `GET /practices/reviews/insights`, which the console does not call.
- Bad: `explain_review` waits for ADR 0196's guard.
- Neutral: the eval's model runs spend model calls only when someone runs them with `--model`.

## Confirmation

- `McpInsightToolsIntegrationTest` checks workspace isolation, admin access and the absence of person fields. It rejects review, item and person filters and checks that the queue head omits `progress`.
- `ReviewHealthServiceTest` checks the thresholds in decision 4. A hidden review can contribute to a stall without revealing when its wait began.
- `StoppedPracticesTest` uses the real gate. It fails when the report leaves out a practice that a switch, a missing model or its definition stops, or names a practice that the same cause does not stop.
- `McpListToolSizeTest` checks that the queue, timing and health results fit the 16 KiB limit.

Not enforced. The changes that add practice insights and `explain_review` must add the checks below before either tool ships.

## Planned checks

- `PracticeInsightServiceTest` must reject the current week, cells with fewer than five people, unanimous cells and totals that include suppressed cells. It must check that a released week stays fixed and that team reviews do not count.
- `McpInsightToolsIntegrationTest` must check that the descriptions of `doesNotApply`, `couldNotDetermine`, `withheld` and `suppressedWeeks` distinguish these states.
- `McpExplainReviewIntegrationTest` must reject grants without `reviews:explain` and exclude text, people, account ids and hidden reviews. It must check the limits in the amendment of 2026-12-07.

## Revisit trigger

- Admins ask for aggregates by repository, team or person. That needs its own data class and consent.
- A workspace asks to hide practice insights from clients, or the two-person trade-off of decision 2 proves too loose.
- The eval shows that an agent merges withheld feedback with missing evidence despite the descriptions.

## Sources

- [MCP specification 2026-07-28, Tools](https://modelcontextprotocol.io/specification/2026-07-28/server/tools) § Structured Content and § Error Handling: structured results with a text copy, and tool errors that a model can act on.
- [MCP specification 2026-07-28, Prompts](https://modelcontextprotocol.io/specification/2026-07-28/server/prompts): prompts are user-controlled and take arguments.
- [Writing effective tools for agents](https://www.anthropic.com/engineering/writing-tools-for-agents): few task-shaped tools, meaningful identifiers, concise results, actionable errors, eval-driven development.
- [Claude Code MCP documentation](https://code.claude.com/docs/en/mcp): the 25,000-token default output limit, and descriptions cut at 4,096 characters.
- [Grafana MCP server](https://github.com/grafana/mcp-grafana) § Context Window Management and [Datadog, Designing MCP tools for agents](https://www.datadoghq.com/blog/engineering/mcp-server-agent-tools): summary first, then drill down by id, with bounded ranges.

## Amendment of 2026-12-07: the insights keep ADR 0125's limits

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice).

The insights follow the accepted protections of [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md). No exception for the reader's own work, and no small-group exception, exists.

- **The cells follow ADR 0125 decision 14 in full.** Each cell of decision 2 counts at least 5 people. A unanimous cell is suppressed. A closed week is released once and never recomputed. A correction can only suppress a released cell.
  - The suppression rules of decision 2 stay and apply on top of this floor.
  - A cell of the reader's own work follows the same floor. The reader's own work is not an exception.
- **`explain_review` exposes observations only where ADR 0125 decision 3 allows it.** It returns the result of a practice for a review of a person's work only inside a required validation or a correction. A correction starts when the person asks for it (ADR 0125 § Consequences). The maintainer's words are "only in required validation, or in a person-started correction". The [ADR 0125 amendment of 2026-12-06](0125-hephaestus-is-never-a-performance-instrument.md#amendment-of-2026-12-06-ordinary-roles-validate-and-staff-reads-follow-decision-3), item 3, defines that validation and who gives it. It replaces the Approve-first step.
  - This also holds when the review is about the reader's own work.
  - Otherwise it returns each practice's status and reason code, and each feedback's destination, state and stop reason, with no result.
- **The source and audience checks stay.** A team review's content goes only to a current member of the team ([ADR 0167](0167-a-project-has-one-reviews-workflow.md), amendment of 2026-12-07, in #6245). The console's overview counts only reviews that its reader may read.
- **This replaces these clauses:**
  - Decision 2: "An admin's own work is never hidden from that admin", the exception for a review that attributes its item only to the reading admin, and the accepted trade-off for cells of two people. Dropping the exception for a review of the reading admin's item is a coordinator decision of 2026-12-07, within the maintainer's "no extra broad self-review exception".
  - § Decision drivers, **Least data**, and § Consequences, the line on new consent: the words "outside the accepted trade-off of decision 2" and "outside the accepted trade-off" are dropped.
  - Decision 5: the consent text of `reviews:explain` promises each practice's result only inside a required validation or a correction.
  - Considered option 5 rejected a floor as too strict for a small team. That cost is now accepted: many cells of a small course team are suppressed.
  - Decision 2: the sentence that the console counts a team's results and feedback for staff.
  - Decision 6: the result of each practice outside the cases above.
  - § Consequences: the line on cells of two people. § Revisit trigger: the two-person trade-off.
  - The planned checks apply the same floor to the reader's own work.

**Planned checks for this amendment:**

- `PracticeInsightServiceTest` must fail when a cell of fewer than 5 people goes out, the reader's own work included, when a unanimous cell goes out, or when a released week changes.
- `McpExplainReviewIntegrationTest` must fail when `explain_review` returns a result outside a required validation or a correction, the reader's own review included.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
No review has a team audience. A board review names no person.
