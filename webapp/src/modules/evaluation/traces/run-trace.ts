import type { FollowedItemTrace, ReviewDetail, RunEvent, RunSummary } from "@/api/types.gen";
import { runReason } from "@/domain/reviews/run-state";
import {
	type PracticeRun,
	runHistory,
	stepHistory,
	type WorkSpan,
} from "@/modules/evaluation/traces/run-history";
import {
	isOpen,
	type LiveReviewData,
	type RecordedRun,
	type RunStep,
	type Selection,
	type Span,
	type StepKind,
	type StepState,
	type WorkflowRun,
} from "@/modules/reviews/runs/shared/live-review";
import { type RunNode, stepName } from "@/modules/reviews/workflows/shared/workflow-graph";

/** What a trace takes from its review: the results, and the practices where the reader sees them. */
export type TracedReview = Pick<ReviewDetail | FollowedItemTrace, "live" | "outcomes"> &
	Partial<Pick<ReviewDetail, "practices">>;

/** One workflow run of the review, with what the page read about it. */
export interface RunFeed {
	summary: RunSummary;
	events: readonly RunEvent[];
	graph?: { name: string; sequence: RunNode[] };
	/** The number of the workflow version that ran. */
	version?: number;
}

type RunHistory = ReturnType<typeof runHistory>;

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

/** One workflow run with its steps and the state of each check, and the journal behind them. */
export interface RunTrace extends RecordedRun {
	history: RunHistory;
}

/** `costs`: the reader may see what the run cost. */
export function runTrace(feed: RunFeed, review: TracedReview, costs: boolean): RunTrace {
	const { summary, events } = feed;
	const history = runHistory(summary, review, events, feed.graph?.sequence ?? []);
	const named = review.live?.workflows.find(({ key }) => key === summary.workflow)?.name;
	const state = STATES.get(summary.state) ?? "queued";
	const absent = isOpen(state) ? "queued" : "skipped";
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
		run: {
			id: summary.run,
			workflow: summary.workflow,
			name: feed.graph?.name ?? named ?? summary.workflow ?? "Workflow",
			version: feed.version,
			state,
			reason: runReason(summary.reason),
			span: start === undefined ? undefined : { start, end: summary.endedAt?.getTime() },
			cost,
			tokens,
			steps: state === "queued" ? [] : runSteps(feed, history, absent),
		},
		checks: new Map(
			history.practices.map((practice) => [
				practice.id,
				{
					name: practice.name,
					state: checkState(practice, absent),
					outcome: practice.outcome,
					reason: practice.reason,
				},
			]),
		),
		history,
	};
}

/** The journal events of the open check or step, which name its stored records. */
export function selectedEvents(
	traces: readonly RunTrace[],
	review: Pick<LiveReviewData, "checks">,
	selected: Selection | undefined,
): { run: string; target?: string; events: RunEvent[] } | undefined {
	const historyOf = (run: string) => traces.find((trace) => trace.run.id === run)?.history;
	if (selected?.kind === "check") {
		const check = review.checks.find((item) => item.id === selected.id);
		const events = check && historyOf(check.run)?.byTarget.get(check.step ?? "");
		return check && { run: check.run, target: check.step, events: events ?? [] };
	}
	if (selected?.kind !== "step") {
		return;
	}
	const history = historyOf(selected.run);
	const [target, ...rest] = selected.id.split("/");
	const inner = target === undefined ? undefined : history?.byTarget.get(target);
	if (inner && rest.length > 0) {
		const node = rest.join("/");
		return { run: selected.run, events: inner.filter((event) => event.node === node) };
	}
	return { run: selected.run, events: history?.byStep.get(selected.id) ?? [] };
}
