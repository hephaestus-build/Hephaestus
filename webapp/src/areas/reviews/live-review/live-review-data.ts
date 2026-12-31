import type {
	FeedbackPlan,
	FollowedItemTrace,
	Problem as RecordedProblem,
	ReviewDetail,
	RunEvent,
	RunSummary,
} from "@/api/types.gen";
import { runHistory, runReason, stepHistory } from "@/areas/reviews/admin/workflows/run-history";
import {
	stepName,
	type PracticeRun,
	type RunNode,
	type WorkSpan,
} from "@/areas/reviews/admin/workflows/workflow-graph";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { reviewStopReasonSentence } from "@/components/practice-vocabulary/review-status-defs";
import {
	isOpen,
	reviewCost,
	type Check,
	type CommentRemoval,
	type CommentState,
	type LiveReviewData,
	type Problem,
	type ReviewState,
	type RunStep,
	type Selection,
	type Span,
	type StepKind,
	type WorkComment,
	type StepState,
	type WorkflowRun,
} from "./live-review";

/** One workflow run of the review, with what the page read about it. */
export interface RunFeed {
	summary: RunSummary;
	events: readonly RunEvent[];
	graph?: { name: string; sequence: RunNode[] };
	/** The number of the workflow version that ran. */
	version?: number;
}

export interface RecordedResult {
	summary: string | null;
	problems: readonly RecordedProblem[];
}

export type RunHistory = ReturnType<typeof runHistory>;

const STATES = new Map<string, StepState>([
	["queued", "queued"],
	["waiting", "waiting"],
	["running", "running"],
	["finished", "finished"],
	["ended", "finished"],
	["failed", "failed"],
	["blocked", "failed"],
	["canceled", "stopped"],
	["notTaken", "skipped"],
	["reused", "reused"],
]);

const KINDS = new Map<string, StepKind>([
	["read", "read"],
	["agent", "model"],
	["each", "parallel"],
	["parallel", "parallel"],
	["waitFor", "wait"],
]);

const REVIEW_STATES = new Map<string, ReviewState>([
	["QUEUED", "queued"],
	["RUNNING", "running"],
	["COMPLETE", "finished"],
	["PARTIAL", "partial"],
	["FAILED", "failed"],
	["CANCELLED", "stopped"],
]);

function toSpan(span: WorkSpan | undefined): Span | undefined {
	return span && { start: span.start, end: span.end, model: span.work };
}

function attemptNote(events: readonly RunEvent[] | undefined) {
	const attempt = Math.max(0, ...(events ?? []).map((event) => event.attempt ?? 0));
	return attempt > 1 ? `Attempt ${attempt}` : undefined;
}

interface Level {
	spans: ReadonlyMap<string, WorkSpan>;
	events: ReadonlyMap<string, RunEvent[]>;
	/** Put before each step identifier, so that the steps of two checks stay apart. */
	prefix: string;
	/** What a step is that no event names: it waits, or the run ended without it. */
	absent: StepState;
}

function step(id: string, name: string, kind: StepKind, level: Level): RunStep {
	const span = level.spans.get(id);
	const events = level.events.get(id);
	const failed = [...(events ?? [])].reverse().find((event) => event.state === "failed");
	return {
		id: level.prefix + id,
		name,
		kind,
		state: STATES.get(span?.state ?? "") ?? level.absent,
		span: toSpan(span),
		note: attemptNote(events),
		reason: span?.state === "failed" ? runReason(failed?.reason) : undefined,
	};
}

/** The steps that the journal names, for a run whose workflow the reader cannot see. */
function recordedSteps(level: Level): RunStep[] {
	return [...level.spans.keys()].map((id) =>
		step(
			id,
			RECORDED_NAMES.get(id) ?? id,
			KINDS.get(level.events.get(id)?.[0]?.operation ?? "") ?? "step",
			level,
		),
	);
}

const RECORDED_NAMES = new Map([
	["source", "Read sources"],
	["judge", "Check the practice"],
]);

function runSteps(feed: RunFeed, history: RunHistory, absent: StepState): RunStep[] {
	const nodes = feed.graph?.sequence ?? [];
	const outside: Level = { spans: history.steps, events: history.byStep, prefix: "", absent };

	const checks = (inner: RunNode[]) =>
		history.practices.map((practice): RunStep => {
			const events = history.byTarget.get(practice.id) ?? [];
			const own = stepHistory(events);
			const level: Level = {
				spans: own.steps,
				events: own.byStep,
				prefix: `${practice.id}/`,
				absent,
			};
			const steps = inner.length > 0 ? graphSteps(inner, level) : recordedSteps(level);
			return {
				id: practice.id,
				name: practice.name,
				kind: "step",
				state: checkState(practice, absent),
				span: toSpan(practice.span),
				note: partsNote(practice),
				reason: practice.reason,
				steps: steps.length > 0 ? steps : undefined,
			};
		});

	function graphSteps(sequence: RunNode[], level: Level): RunStep[] {
		return sequence.flatMap((node): RunStep[] => {
			// A loop, a branch and a helper hold steps. The journal records no step for them.
			if (node.id === undefined) {
				return [...graphSteps(node.body, level), ...graphSteps(node.otherwise ?? [], level)];
			}
			if (node.id === history.group && level === outside) {
				return [group(node.id, stepName(node), checks(node.body))];
			}
			const inner = graphSteps(node.body, level);
			return [
				{
					...step(node.id, stepName(node), KINDS.get(node.kind) ?? "step", level),
					steps: inner.length > 0 ? inner : undefined,
				},
			];
		});
	}

	if (nodes.length > 0) {
		const steps = graphSteps(nodes, outside);
		return history.group === undefined && history.practices.length > 0
			? [...steps, group("targets", "Check practices", checks([]))]
			: steps;
	}
	const steps = recordedSteps(outside);
	return history.practices.length > 0
		? [...steps, group("targets", "Check practices", checks([]))]
		: steps;
}

/** The step that holds the checks. Its time is the time of its checks. */
function group(id: string, name: string, steps: RunStep[]): RunStep {
	const spans = steps.flatMap((item) => (item.span ? [item.span] : []));
	const open = steps.some((item) => isOpen(item.state));
	const ends = spans.map((span) => span.end ?? 0);
	let state: StepState = "finished";
	if (open) {
		state = spans.length > 0 ? "running" : "queued";
	} else if (steps.every((item) => item.state === "skipped" || item.state === "stopped")) {
		state = steps[0]?.state ?? "skipped";
	}
	return {
		id,
		name,
		kind: "parallel",
		state,
		span:
			spans.length > 0
				? {
						start: Math.min(...spans.map((span) => span.start)),
						end: open ? undefined : Math.max(...ends),
					}
				: undefined,
		note: `${steps.filter((item) => item.state === "finished" || item.state === "reused").length} of ${steps.length}`,
		steps,
	};
}

function checkState(practice: PracticeRun, absent: StepState): StepState {
	return STATES.get(practice.state ?? practice.span?.state ?? "") ?? absent;
}

function partsNote(practice: PracticeRun) {
	if (practice.parts === undefined || practice.parts < 2) {
		return;
	}
	const parts = `${practice.parts} parts`;
	return practice.unanswered !== undefined && practice.unanswered > 0
		? `${parts} · ${practice.unanswered} without an answer`
		: parts;
}

function problem(recorded: RecordedProblem): Problem {
	const cited = recorded.citations.find((citation) => citation.path !== null);
	let place: string | undefined;
	if (cited?.path != null) {
		place =
			cited.startLine === null
				? cited.path
				: codeCitationLocator({
						path: cited.path,
						startLine: cited.startLine,
						endLine: cited.endLine ?? undefined,
					});
	}
	return {
		id: recorded.id,
		summary: recorded.summary,
		nextStep: recorded.nextStep ?? undefined,
		place,
		evidence: recorded.citations.find((citation) => citation.piece !== null)?.piece ?? undefined,
	};
}

function reviewState(status: string, stopping: boolean, runs: readonly WorkflowRun[]) {
	const state =
		REVIEW_STATES.get(status) ??
		// A status that this build does not know: the runs say whether the review still works.
		(runs.some((run) => isOpen(run.state)) ? "running" : "finished");
	return stopping && (state === "queued" || state === "running") ? "stopping" : state;
}

function shortVersion(version: string | null | undefined) {
	if (version == null || version === "") {
		return;
	}
	// The server's key of a change is `scm.pull_request:v1:<base>:<head>:<digest>`. Its head is the
	// commit that was reviewed. Every other key with colons, and the digest of a document, means
	// nothing to a reader.
	const commit = /^(?:scm\.pull_request:v1:[^:]*:)?(?<commit>[0-9a-f]{40})(?::|$)/u.exec(version)
		?.groups?.commit;
	return commit?.slice(0, 7) ?? (/:|^[0-9a-f]{64}$/u.test(version) ? undefined : version);
}

export interface LiveReviewInput {
	review: ReviewDetail | FollowedItemTrace;
	feeds: readonly RunFeed[];
	/** The recorded results that the page has read, by their identifier. */
	results: ReadonlyMap<string, RecordedResult>;
	/** The reader may see what the review cost. */
	costs: boolean;
}

export function liveReview({ review, feeds, results, costs }: LiveReviewInput) {
	const own = "review" in review;
	const histories = new Map<string, RunHistory>();
	const runs = feeds.map((feed): WorkflowRun => {
		const { summary, events } = feed;
		const history = runHistory(summary, review, events, feed.graph?.sequence ?? []);
		histories.set(summary.run, history);
		const state = STATES.get(summary.state) ?? "queued";
		const tokens = events
			.flatMap((event) => event.attempts)
			.reduce((sum, call) => sum + call.inputTokens + call.outputTokens, 0);
		const start = summary.startedAt?.getTime();
		// The server leaves the cost out when a call has no recorded price. Zero is the price of a model that costs nothing.
		let cost: WorkflowRun["cost"];
		if (costs && tokens > 0) {
			cost = summary.costUsd ?? null;
		} else if (costs && summary.costUsd !== undefined && summary.costUsd > 0) {
			cost = summary.costUsd;
		}
		return {
			id: summary.run,
			name: feed.graph?.name ?? summary.workflow ?? "Workflow",
			version: feed.version,
			state,
			reason: runReason(summary.reason),
			span: start === undefined ? undefined : { start, end: summary.endedAt?.getTime() },
			cost,
			tokens,
			steps:
				state === "queued" ? [] : runSteps(feed, history, isOpen(state) ? "queued" : "skipped"),
		};
	});
	const checks = runs.flatMap((run) => {
		const history = histories.get(run.id);
		return review.outcomes
			.filter((target) => target.run === run.id)
			.map((target): Check => {
				const practice = history?.practices.find((item) => item.id === target.target);
				const result = target.resultId === undefined ? undefined : results.get(target.resultId);
				return {
					id: `${run.id}/${target.target}`,
					run: run.id,
					practice: String(target.practiceId),
					practiceName: practice?.name ?? target.practiceName ?? "Practice",
					state: practice
						? checkState(practice, isOpen(run.state) ? "queued" : "skipped")
						: "queued",
					outcome: practice?.outcome,
					summary: result?.summary ?? undefined,
					reason: practice?.reason,
					problems: result?.problems.map(problem) ?? [],
					step: target.target,
				};
			});
	});
	const record = own ? review.review : review;
	const starts = feeds.flatMap(({ summary }) => (summary.startedAt ? [summary.startedAt] : []));
	const version = shortVersion(record.itemVersion);
	const feedback = [
		feedbackSentence(record.feedbackAfterReview, "work"),
		own ? feedbackSentence(record.feedbackAfterReview, "personal") : undefined,
	].filter((sentence) => sentence !== undefined);
	const data: LiveReviewData = {
		work: review.item.reference,
		personal: own,
		version: version === undefined ? undefined : `Reviewed version ${version}`,
		startedBy: { cause: definitionFor(REVIEW_ORIGIN_DEFS, record.origin).label },
		state: reviewState(review.live.status, review.live.stopping, runs),
		reason:
			review.live.stopReason === undefined
				? undefined
				: reviewStopReasonSentence(review.live.stopReason),
		feedback: feedback.length > 0 ? feedback : undefined,
		queuedAt: own ? review.review.createdAt : review.orderedAt,
		startedAt: starts.length > 0 ? new Date(Math.min(...starts.map(Number))) : undefined,
		endedAt: record.completedAt ?? undefined,
		...reviewCost(runs),
		tokens: runs.reduce((sum, run) => sum + (run.tokens ?? 0), 0),
		runs,
		checks,
	};
	return { data, histories };
}

/** The journal events of the open check or step, which name its stored records. */
export function selectedEvents(
	histories: ReadonlyMap<string, RunHistory>,
	review: Pick<LiveReviewData, "checks">,
	selected: Selection | undefined,
): { run: string; target?: string; events: RunEvent[] } | undefined {
	if (selected?.kind === "check") {
		const check = review.checks.find((item) => item.id === selected.id);
		const events = check && histories.get(check.run)?.byTarget.get(check.step ?? "");
		return check && { run: check.run, target: check.step, events: events ?? [] };
	}
	if (selected?.kind !== "step") {
		return;
	}
	const history = histories.get(selected.run);
	const [target, ...rest] = selected.id.split("/");
	const inner = target === undefined ? undefined : history?.byTarget.get(target);
	if (inner && rest.length > 0) {
		const node = rest.join("/");
		return { run: selected.run, events: inner.filter((event) => event.node === node) };
	}
	return { run: selected.run, events: history?.byStep.get(selected.id) ?? [] };
}

/** The open run, check or step as one value of the address. */
export function selectionAddress(selected: Selection | undefined) {
	switch (selected?.kind) {
		case "run":
		case "check": {
			return { step: selected.id };
		}
		case "step": {
			return { step: `${selected.run}/${selected.id}` };
		}
		case undefined: {
			return {};
		}
	}
}

export function selectionAt(
	review: Pick<LiveReviewData, "runs" | "checks">,
	{ step: value }: { step?: string },
): Selection | undefined {
	if (value !== undefined) {
		if (review.checks.some((check) => check.id === value)) {
			return { kind: "check", id: value };
		}
		const run = review.runs.find((item) => value === item.id || value.startsWith(`${item.id}/`));
		if (run) {
			return value === run.id
				? { kind: "run", id: run.id }
				: { kind: "step", run: run.id, id: value.slice(run.id.length + 1) };
		}
	}
	return undefined;
}

const COMMENT_STATES = new Map<string, CommentState>([
	["PLANNED", "waiting"],
	["SAYING", "sending"],
	["SAID", "sent"],
	["CLOSED", "leftOut"],
]);

const COMMENT_REMOVALS = new Map<string | undefined, CommentRemoval>([
	["AVAILABLE", "available"],
	["ASKED", "asked"],
	["HELD", "held"],
	["FAILED", "failed"],
]);

/**
 * The comments of the feedback plan. One comment can tell several problems: its entries share a key
 * until somebody confirms it, and for the author of the work also after that. A state that this build does not know is left out.
 */
export function workComments(
	plan: FeedbackPlan,
	checks: readonly Pick<Check, "problems">[],
): WorkComment[] {
	const summaries = new Map(
		checks.flatMap((check) => check.problems.map(({ id, summary }) => [id, summary] as const)),
	);
	const comments = new Map<string, WorkComment>();
	for (const entry of plan.entries) {
		let state = entry.unsure ? "unconfirmed" : COMMENT_STATES.get(entry.state);
		if (state === undefined) {
			continue;
		}
		// Hephaestus can plan a new comment about the problem after one was removed.
		if (entry.removal === "REMOVED" && (state === "sent" || state === "leftOut")) {
			state = "removed";
		}
		const id = entry.sendKey ?? entry.commentKey ?? `${entry.problemId}/${entry.person ?? ""}`;
		const summary = summaries.get(entry.problemId);
		const problems = comments.get(id)?.problems ?? [];
		comments.set(id, {
			id,
			state,
			problems: summary === undefined ? problems : [...new Set([...problems, summary])],
			answered:
				entry.decidedAt === undefined && entry.decidedBy === undefined
					? undefined
					: { by: entry.decidedBy, at: entry.decidedAt },
			removal: COMMENT_REMOVALS.get(entry.removal),
			removalKey: entry.commentKey,
		});
	}
	return [...comments.values()];
}
