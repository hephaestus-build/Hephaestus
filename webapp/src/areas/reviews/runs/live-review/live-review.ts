import type { EvidencePiece } from "@/api/types.gen";
import type { ProviderReference } from "@/domain/items/item-reference";
import type { Outcome } from "@/domain/reviews/outcome-defs";

/** Where one step, one check or one workflow run stands. */
export type StepState =
	| "queued"
	| "running"
	| "waiting"
	| "finished"
	| "failed"
	| "stopped"
	| "reused"
	| "skipped";

/** The status of the review. `stopping`: someone canceled it and it has not ended yet. */
export type ReviewState =
	| "queued"
	| "running"
	| "stopping"
	| "finished"
	| "partial"
	| "failed"
	| "stopped";

/** Milliseconds on the clock of the review. An open span has no end. */
export interface Span {
	start: number;
	end?: number;
	/** The intervals in which a model worked. The rest of the span is reading and waiting. */
	model?: readonly { start: number; end: number }[];
}

export type StepKind = "read" | "model" | "parallel" | "wait" | "step";

export interface RunStep {
	id: string;
	name: string;
	kind: StepKind;
	state: StepState;
	span?: Span;
	/** A short fact beside the name: "14 of 16 files", "Round 2". */
	note?: string;
	/** Why the step failed, waits or was left out. */
	reason?: string;
	steps?: readonly RunStep[];
}

export interface WorkflowRun {
	id: string;
	name: string;
	version?: number;
	state: StepState;
	reason?: string;
	span?: Span;
	/** Absent where the reader does not see cost, or before a model call. Null where a call has no recorded price. Zero where the model costs nothing. */
	cost?: number | null;
	tokens?: number;
	/** What the run took over from its last run on this work. */
	continued?: string;
	steps: readonly RunStep[];
}

export interface Problem {
	id: string;
	summary: string;
	nextStep?: string;
	/** The place in the tool's own words: "overnight.ts · Line 43". */
	place?: string;
	evidence?: EvidencePiece;
	/** Its history over the versions of the work: "First found in commit 4c1d9e0". */
	history?: string;
}

/** What one workflow run decided, or is deciding, for one practice. */
export interface Check {
	id: string;
	run: string;
	practice: string;
	practiceName: string;
	state: StepState;
	outcome?: Outcome;
	summary?: string;
	/** Why the check has no result. */
	reason?: string;
	problems: readonly Problem[];
	/** The step of the run that holds the check. */
	step?: string;
}

/** `unconfirmed`: Hephaestus sent it, and nobody could confirm that it is on the work. */
export type CommentState = "waiting" | "sending" | "sent" | "unconfirmed" | "leftOut" | "removed";

/** What the author of the work can do about a comment, or what became of their request. */
export type CommentRemoval = "available" | "asked" | "held" | "failed";

/** What Hephaestus planned to say or said on the work itself. */
export interface WorkComment {
	id: string;
	state: CommentState;
	/** The problems that it tells, each in one sentence. Empty where this review does not have them. */
	problems: readonly string[];
	/** The last answer of a person to whether an unconfirmed comment is on the work. */
	answered?: { by?: string; at?: Date };
	/** Absent when Hephaestus cannot remove it, or this reader may not ask. */
	removal?: CommentRemoval;
	/** Names the comment in a request to remove it. Only the author of the work has it. */
	removalKey?: string;
}

export interface LiveReviewData {
	work: ProviderReference;
	/** The reader looks at a review of their own work. The page then uses the words of their own pages. */
	personal?: boolean;
	/** The reviewed version in the tool's words: "Commit c86e439", "Version 4". */
	version?: string;
	startedBy?: { cause: string; person?: ProviderReference };
	state: ReviewState;
	reason?: string;
	/** Where the feedback of the review went, one sentence for each destination that has one. */
	feedback?: readonly string[];
	queuedAt: Date;
	startedAt?: Date;
	endedAt?: Date;
	/** What the workflows with a price cost together. Null where none has a recorded price. */
	cost?: number | null;
	/** How many workflows made a call without a recorded price. `cost` leaves them out. */
	unpriced?: number;
	tokens?: number;
	runs: readonly WorkflowRun[];
	checks: readonly Check[];
}

export type Selection =
	| { kind: "check"; id: string }
	| { kind: "run"; id: string }
	| { kind: "step"; run: string; id: string };

const OPEN: ReadonlySet<StepState> = new Set(["queued", "running", "waiting"]);

export function isOpen(state: StepState) {
	return OPEN.has(state);
}

export function hasEnded(state: ReviewState) {
	return state !== "queued" && state !== "running" && state !== "stopping";
}

/** A check without a result that is no longer open: the review did not check the practice. */
export function isUnchecked(check: Check) {
	return check.outcome === undefined && !isOpen(check.state);
}

/**
 * The status that the page shows. A review that ran to its end is complete only when each practice
 * has a result. The same checks make the bar of the summary.
 */
export function shownState(review: Pick<LiveReviewData, "state" | "checks">): ReviewState {
	return review.state === "finished" && review.checks.some(isUnchecked) ? "partial" : review.state;
}

/** The practices that the review did not check, each counted once. */
export function uncheckedPractices(checks: readonly Check[]) {
	return new Set(checks.filter(isUnchecked).map((check) => check.practice)).size;
}

/** The cost of a review from its workflow runs. A run without a price is counted, never read as zero. */
export function reviewCost(
	runs: readonly Pick<WorkflowRun, "cost">[],
): Pick<LiveReviewData, "cost" | "unpriced"> {
	const known = runs.flatMap((run) => (typeof run.cost === "number" ? [run.cost] : []));
	const unpriced = runs.filter((run) => run.cost === null).length;
	const sum = known.reduce((total, price) => total + price, 0);
	// With a price missing, a sum of zero is not "Free": nothing is known to have cost anything.
	if (unpriced > 0 && sum === 0) {
		return { cost: null, unpriced };
	}
	return known.length > 0 ? { cost: sum, unpriced } : {};
}

export const TALLY_ORDER = [
	"NOT_MET",
	"COULD_NOT_DETERMINE",
	"unchecked",
	"open",
	"MET",
	"DOES_NOT_APPLY",
] as const;
export type TallyKey = (typeof TALLY_ORDER)[number];

export function tallyKey(check: Check): TallyKey {
	if (check.outcome !== undefined) {
		return check.outcome;
	}
	return isOpen(check.state) ? "open" : "unchecked";
}

export function tally(checks: readonly Check[]) {
	const counts = new Map<TallyKey, number>();
	for (const check of checks) {
		const key = tallyKey(check);
		counts.set(key, (counts.get(key) ?? 0) + 1);
	}
	return TALLY_ORDER.flatMap((key) => {
		const count = counts.get(key);
		return count === undefined ? [] : [{ key, count }];
	});
}

export interface PracticeRow {
	practice: string;
	name: string;
	/** One entry per workflow run, in the order of the runs. */
	checks: readonly (Check | undefined)[];
}

/** One row per practice. Problems and missing checks come first; nothing is ranked. */
export function practiceRows(data: Pick<LiveReviewData, "runs" | "checks">): PracticeRow[] {
	const rows = new Map<string, PracticeRow & { order: number }>();
	for (const check of data.checks) {
		const row = rows.get(check.practice) ?? {
			practice: check.practice,
			name: check.practiceName,
			checks: data.runs.map(() => undefined),
			order: TALLY_ORDER.length,
		};
		const index = data.runs.findIndex((run) => run.id === check.run);
		row.checks = row.checks.map((item, at) => (at === index ? check : item));
		row.order = Math.min(row.order, TALLY_ORDER.indexOf(tallyKey(check)));
		rows.set(check.practice, row);
	}
	return [...rows.values()].sort((a, b) => a.order - b.order);
}

export function findStep(steps: readonly RunStep[], id: string): RunStep | undefined {
	for (const step of steps) {
		const found = step.id === id ? step : findStep(step.steps ?? [], id);
		if (found) {
			return found;
		}
	}
	return undefined;
}

/** The steps that work now, deepest first, so the name says what is read or asked. */
export function activeSteps(steps: readonly RunStep[]): RunStep[] {
	return steps.flatMap((step) => {
		if (step.state !== "running" && step.state !== "waiting") {
			return [];
		}
		const inner = activeSteps(step.steps ?? []);
		return inner.length > 0 ? inner : [step];
	});
}

export function axisOf(data: LiveReviewData, now: number) {
	const start = (data.startedAt ?? data.queuedAt).getTime();
	const ends = data.runs.map((run) => run.span?.end ?? now);
	const end = data.endedAt?.getTime() ?? Math.max(start, ...ends);
	return { start, end: Math.max(end, start + 1) };
}

export function spanSeconds(span: Span, now: number) {
	return Math.max(0, (span.end ?? now) - span.start) / 1000;
}

export interface StepInRun {
	run: WorkflowRun;
	step: RunStep;
	/** The step that holds it. */
	inside?: RunStep;
}

/** Each step of a run. A step stands after the steps that it holds. */
function stepsOf(run: WorkflowRun, steps = run.steps, inside?: RunStep): StepInRun[] {
	return steps.flatMap((step) => [...stepsOf(run, step.steps ?? [], step), { run, step, inside }]);
}

/**
 * The failed step with the earliest recorded end. When a step and the step that holds it
 * ended at the same time, the inner step is first: it is the cause.
 */
export function firstFailure(runs: readonly WorkflowRun[]) {
	let first: (StepInRun & { at: number }) | undefined;
	for (const found of runs.flatMap((run) => stepsOf(run))) {
		const at = found.step.span?.end;
		if (
			found.step.state === "failed" &&
			at !== undefined &&
			(first === undefined || at < first.at)
		) {
			first = { ...found, at };
		}
	}
	return first;
}

/**
 * The waiting step that took longest. A wait that is still open counts up to now.
 * Less than a second is no wait.
 */
export function longestWait(runs: readonly WorkflowRun[], now: number) {
	let longest: (StepInRun & { seconds: number; open: boolean }) | undefined;
	for (const found of runs.flatMap((run) => stepsOf(run))) {
		const { kind, span, state } = found.step;
		const open = span?.end === undefined;
		if (kind !== "wait" || span === undefined || (open && !isOpen(state))) {
			continue;
		}
		const seconds = spanSeconds(span, now);
		if (seconds >= 1 && seconds > (longest?.seconds ?? 0)) {
			longest = { ...found, seconds, open };
		}
	}
	return longest;
}

export function modelSeconds(span: Span) {
	return (span.model ?? []).reduce((sum, part) => sum + part.end - part.start, 0) / 1000;
}
