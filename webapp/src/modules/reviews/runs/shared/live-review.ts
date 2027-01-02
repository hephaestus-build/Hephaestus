import type { EvidencePiece, ReviewWorkflow } from "@/api/types.gen";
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
type ReviewState =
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
	/** The key of the workflow that it ran, by which the review names it. */
	workflow?: string;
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
	/** The result that the check recorded. */
	checkId?: string;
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
	/** Whether each workflow of the review has its answer. Empty for a test, which has checks instead. */
	workflows: readonly ReviewWorkflow[];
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

export function findStep(steps: readonly RunStep[], id: string): RunStep | undefined {
	for (const step of steps) {
		const found = step.id === id ? step : findStep(step.steps ?? [], id);
		if (found) {
			return found;
		}
	}
	return undefined;
}

export function spanSeconds(span: Span, now: number) {
	return Math.max(0, (span.end ?? now) - span.start) / 1000;
}

export function modelSeconds(span: Span) {
	return (span.model ?? []).reduce((sum, part) => sum + part.end - part.start, 0) / 1000;
}

/** One workflow run of the review, as its trace supplies it. */
export interface RecordedRun {
	run: WorkflowRun;
	/** Where each check stands, by the target that it has in the run. */
	checks: ReadonlyMap<string, Pick<Check, "state" | "outcome" | "reason"> & { name: string }>;
	/**
	 * The history of the run was not read. Without it, a practice without a recorded outcome would
	 * read as waiting or skipped.
	 */
	unread?: boolean;
}

/** A read of the runs failed. */
interface RunsFailure {
	/** Every run was read before, so the page shows the last state of each one. */
	read: boolean;
	error: unknown;
	pending: boolean;
	onRetry: () => void;
}

/** The workflow runs of a review, as their traces supply them. */
export interface ReviewRuns {
	runs: readonly RecordedRun[];
	failure?: RunsFailure;
	/** How many runs have a history that the reader cannot open: it expired, was deleted, or is refused. */
	unavailable: number;
	/** The live connection dropped. The runs show their last state. */
	reconnecting: boolean;
	/** The run through which the reader may stop the review. */
	stoppable?: string;
}

export interface LiveReviewAddress {
	workspaceSlug: string;
	reviewId: string;
	/** The reader looks at a review of their own work, through their own reads. */
	own: boolean;
	/** Only this run of the review. */
	run?: string;
}
