# ADR 0172: An admin's MCP client reads how Hephaestus performs in aggregate, and explains one review only with consent

**Status:** Proposed
**Date:** 2026-11-30
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) (§ Data contract: "No tool returns … any count of results, outcomes or feedback"; its revisit trigger "Admins ask to read outcomes or feedback from a client")

**Builds on:** [ADR 0169](0169-an-mcp-client-drafts-a-mentoring-plan-under-its-own-scopes-and-only-the-browser-publishes-it.md) (one scope for each tool, and a consent page that narrows the scopes), [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (trial output follows each person's AI choice)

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

- **Parity.** A tool calls the handler that the web app calls, with the same role and tenancy. It adds no rule and drops no rule.
- **Aggregate first.** One call answers "how are we doing". Detail comes from the tool for one object.
- **Feedback earns trust or it is not sent** (AGENTS.md, rule 1). A tool never reports withheld feedback as missing evidence, and never turns a stop reason into a claim about someone's work.
- **Least data.** An aggregate names no review, item or person. A read about one person's work needs consent, and follows that person's AI choice.
- **Measured.** An eval of admin tasks checks each tool change.

## Considered options

1. **No insight tools; admins use the web app.** It leaves the code-red finding open: an admin's agent cannot see an outage.
2. **Everything under `practices:read`, per review too.** Every existing grant gains the results of each person's work without consent. Rejected.
3. **A second endpoint for insights.** A second resource, consent and revocation path. Rejected for the reason ADR 0169 gives.
4. **A new scope for aggregates too.** Every connected admin approves again, and every insight tool waits for ADR 0169's guard. The suppression rule of decision 1 protects what the scope would protect. Rejected.
5. **Aggregates under `practices:read` with small counts suppressed, and the explanation of one review under its own consented scope (chosen).**

## Decision

### Workspace aggregates are a data class of `practices:read`

1\. **A new data class, workspace aggregates**, joins ADR 0110 § Data contract.
It holds counts, rates and durations over the whole workspace or over one practice, for a range of the last 7, 30 or 90 days that ends now.
It never breaks a count down by review, item, person, repository or team.
Its reason and state values are codes from the server's known lists. A code outside them goes out as `UNKNOWN`.

- **A small count does not go out.** Where a practice has fewer than 5 results in the range, its result and feedback counts go out as `null` with `suppressed: true`. The same rule holds for the workspace totals and for each count of `count_feedback`. A narrow range or a quiet practice thus cannot reduce an aggregate to one review.
- **No time bucket shorter than a week goes out.** A 30- or 90-day range gives weekly buckets. A 7-day range gives none.
- The bullet "No tool returns … any count of results, outcomes or feedback for a review, an item or a person" stands. A workspace aggregate with at least 5 results is a figure about the group, not about one review, item or person.

**Why no new scope.** ADR 0110's revisit trigger asks for a scoped, consented read of outcomes or feedback.
A per-review read gets one (decision 4).
For aggregates, a new scope would make every connected admin approve again, and it would hold every insight tool until ADR 0169's guard ships, while the code-red gap stays open.
What a scope protects is one person's work reaching the admin's model.
The suppression rule keeps every aggregate at the size of a group, and a count is not a person's work, which each person's AI choice governs.
The admin reads the same figures in the console.

2\. **The aggregate tools.** Each maps to one handler (`@McpToolFor`), needs the workspace admin role, and reads under `practices:read`. Each takes `days` (7, 30 or 90; 7 by default).

| Tool | Maps to | Returns |
| --- | --- | --- |
| `get_review_queue` | `ReviewOverviewController.getPracticeReviewQueue` | running, waiting and held-for-budget counts, the oldest wait, reviews finished in the last hour and day, and the rate per hour, as they stand now. The head of the queue as review id, job status, held for budget, item reference and since. It takes no `days` |
| `get_review_timing` | `ReviewOverviewController.getPracticeReviewTiming` | median and 90th percentile of each stage, and the share of each stage, over the range; reviews waiting long, as they stand now; finished after merge and feedback withheld as merged, over the range |
| `get_practice_insights` | `ReviewOverviewController.getPracticeReviewOverview` | review counts by status; result counts (met, not met, does not apply, could not determine), results marked incorrect, and feedback counts by state: in total, for each practice, and in weekly buckets |
| `count_feedback` | `FeedbackReviewController.reasons` and `.locations` | feedback counts by stop reason or by location, for a state, practice, group, destination and range |

- The queue head is operational facts of ADR 0110 (ids, statuses, times), as `list_reviews` returns them. It leaves out `progress`: an attempt's ended practices stay private until the review's last attempt admits them (ADR 0063).
- `count_feedback` takes no review id and no item id, although the handler's filter accepts both.
- A practice goes out by slug and name, as workspace configuration. A group goes out by slug.
- `get_practice_insights` has no practice filter, because its handler has none. It returns every practice, and a client reads the practice it needs.
- **Each count says what it is not**, in the output schema's descriptions, in the review glossary's words:
  - `doesNotApply`: the practice's condition is absent from the work. It is not a failure and not a finding.
  - `couldNotDetermine`: the practice ran and could not decide. It is not a finding about the work.
  - `withheld`: feedback was produced and held back for the stop reason that `count_feedback` names. It is never missing evidence.
  - A stage time or a failed review is about Hephaestus's operation, never about anyone's work.

3\. **`get_review_health` names what an admin should act on.** It maps to a new `GET /practices/reviews/health` on `ReviewOverviewController`, which the workspace console reads too.
`ReviewHealthService` reads the sources in the table below. It stores nothing and adds no query.
Each problem has a code, a severity, the counts that prove it, and the tool that drills down.
Every problem is about Hephaestus's operation or the workspace's configuration, never about anyone's work.

| Code | When | Source |
| --- | --- | --- |
| `QUEUE_STALLED` | reviews wait, none finished in the last hour, and the oldest wait is longer than 30 minutes and longer than the 90th percentile of the queue stage of the last 7 days | `ReviewQueueService`, `ReviewTimingService` |
| `QUEUE_HELD_FOR_BUDGET` | reviews are held for budget | `ReviewQueueService` |
| `PRACTICE_UNDECIDED` | over the last 7 days, a practice could not determine at least half of its results, with at least 5 results | `ReviewOverviewService` |
| `DELIVERY_PAUSED` | feedback delivery is paused | `PracticeReviewSettingsService` (`deliveryStatus`) |
| `FEEDBACK_OFF` | every practice in use has the effective feedback mode Off | `PracticeService` (each practice's effective mode) |
| `NOTHING_IN_SCOPE` | the review scope selects no repository or no person | `PracticeReviewSettingsService` (`scopeSummary`) |

A threshold is a constant in `ReviewHealthService`, not configuration.
A rule that needs a fact that no service computes, such as the runs of one practice that failed, waits for that fact. It does not add a store.

### Explaining one review needs its own scope

4\. **A new scope, `reviews:explain`.** It follows ADR 0169 decisions 1–2a: the tool declares its scope, the guard compares it, and the consent page lists it with its own checkbox.
It implies no other scope, and no other scope implies it.
Its consent text says: "Read, for one review at a time, each practice's result and what became of its feedback."
**Order.** ADR 0169's guard changes every tool. If it has not shipped when `explain_review` is ready, the guard ships first in its own pull request, under ADR 0169, with its own panel. `explain_review` follows it.

5\. **`explain_review`** reads `ReviewSummaryQueryService.detail` and `FeedbackReadService.list` for one review id: the services of `ReviewSummaryController.get` and `FeedbackReviewController.list`.
It projects them to a new record, as every tool does: no `startedBy`, `person`, body preview or other text.

- For each practice: its status and reason code, and its result (met, not met, does not apply, could not determine).
- For each feedback of the review: its destination, state and stop reason code.
- It returns no claim, quote, citation, title or feedback body.
- **The result and the feedback follow each person's AI choice**, as trial output does (ADR 0110, Update 2026-11-16). The people are the ones that the review attributes the item to, as model routing reads them. The result and the feedback go out only when each of them chose **Cloud**. Work attributed to nobody, a suppressed person or source, and an account that is gone have no one who chose **Cloud**. Otherwise each result is `NOT_SHARED`, and no feedback goes out, because a feedback state or stop reason can reveal the result. The practice status and its reason code still go out: they say what Hephaestus did, not what it found.
- A hidden or unavailable review (`contentState`) returns no practices, as `get_review` does.

6\. **`find_item`** resolves `owner/name#12` or `owner/name!12` to the item id that `list_reviews` takes, by the repository's name with owner and the number. It parses no URL (ADR 0110 § Surfaces). It needs `practices:read`.

### Prompts

7\. **Two prompts, which the user chooses.** The endpoint declares the `prompts` capability.

- `weekly_health_check`: call `get_review_health`, then `get_review_queue`, `get_practice_insights` and `count_feedback` for 7 days, and report what changed and what to act on.
- `why_no_feedback(item)`: call `find_item`, `list_reviews` for the item, then `explain_review`. If the client lacks `reviews:explain`, say which scope to approve. Say which practice did not apply, which could not decide, and which feedback was withheld and why, and never call one of them missing evidence.

### The eval

8\. **An admin-task eval in two tiers.**

- **Gate: the task paths.** `McpAdminTaskEvalIntegrationTest` seeds a workspace with fixed reviews, results and feedback. For each of 15 admin tasks, it runs the shortest tool path over real HTTP and checks that the answer is in the results. It records the calls and the bytes of each task. It runs in the integration tier on every pull request, so a tool change that makes a task unanswerable, or makes its path longer or larger, fails.
- **Advisory: a model runs the tasks.** `scripts/mcp-eval/` runs a model on the same tasks against the same seed, three times each, through the CI model endpoint. It reports success, tool calls, tokens and the largest result. It runs nightly and on a pull request labelled `mcp-eval`. A pull request that changes a tool description posts its numbers beside the last nightly run.

## Consequences

- Good: one call shows an outage, a backlog or a practice that never decides, without a new store or query.
- Good: the console and the client read the same health problems from one service.
- Good: "why no feedback" has an answer that shows a person's result only with that person's AI choice and the admin's consent.
- Bad: every existing `practices:read` grant gains workspace aggregates without new consent. Suppression keeps them at the size of a group, and the admin reads them in the console today.
- Bad: a quiet practice shows no counts until it has 5 results in the range.
- Bad: `explain_review` waits for ADR 0169's guard.
- Bad: the advisory eval calls a model nightly through the CI model endpoint, which depends on staging.

## Confirmation

- `McpInsightToolsIntegrationTest` fails when an aggregate tool returns an account id, accepts a review or item filter, returns `progress` in the queue head, returns a count below the suppression threshold, returns a bucket shorter than a week, or answers for another workspace.
- `McpInsightToolsIntegrationTest` also fails when an output schema does not describe `doesNotApply`, `couldNotDetermine` and `withheld` with what each is not.
- `ReviewHealthServiceTest` fails when a rule fires below its threshold or stays silent above it, one test for each row of decision 3.
- `McpExplainReviewIntegrationTest` fails when `explain_review` answers a grant without `reviews:explain`, or returns text. It also fails when it returns a result or a feedback for a person who did not choose **Cloud**, for work attributed to nobody, or for an account that is gone.
- `McpListToolSizeTest` holds every aggregate tool's largest result under 16 KiB.
- `McpAdminTaskEvalIntegrationTest` fails when a task's answer is not in its path's results, or its path grows in calls or bytes past its recorded budget.

## Revisit trigger

- Admins ask for aggregates by repository, team or person. That needs its own data class and consent.
- A workspace asks to hide practice aggregates from clients, or the threshold of 5 results proves too small.
- The eval shows that an agent merges withheld feedback with missing evidence despite the descriptions.

## Sources

- [MCP specification 2026-07-28, Tools](https://modelcontextprotocol.io/specification/2026-07-28/server/tools) § Structured Content and § Error Handling: structured results with a text copy, and tool errors that a model can act on.
- [MCP specification 2026-07-28, Prompts](https://modelcontextprotocol.io/specification/2026-07-28/server/prompts): prompts are user-controlled and take arguments.
- [Writing effective tools for agents](https://www.anthropic.com/engineering/writing-tools-for-agents): few task-shaped tools, meaningful identifiers, concise results, actionable errors, eval-driven development.
- [Claude Code MCP documentation](https://code.claude.com/docs/en/mcp): the 25,000-token default output limit, and descriptions cut at 4,096 characters.
- [Grafana MCP server](https://github.com/grafana/mcp-grafana) § Context Window Management and [Datadog, Designing MCP tools for agents](https://www.datadoghq.com/blog/engineering/mcp-server-agent-tools): summary first, then drill down by id, with bounded ranges.
