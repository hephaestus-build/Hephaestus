import type { RunSummary } from "@/api/types.gen";
import { ITEM_KIND } from "@/domain/items/item-kinds";

export const REVIEWABLE_ON_DEMAND: ReadonlySet<string> = new Set([
	ITEM_KIND.pullRequest,
	ITEM_KIND.mergeRequest,
	ITEM_KIND.workItem,
	ITEM_KIND.issue,
]);

/** When the last run ended; undefined while a run is open and where no run is listed. */
export function runsEndedAt(runs: readonly Pick<RunSummary, "endedAt">[]): Date | undefined {
	const ended = runs.map((run) => run.endedAt).filter((at) => at !== undefined);
	return ended.length === 0 || ended.length !== runs.length
		? undefined
		: new Date(Math.max(...ended.map((at) => at.getTime())));
}

export const REVIEW_RECORD_LABELS = {
	review: "Review",
	check: "Check",
	problem: "Problem",
	feedback: "Feedback",
	item: "Work",
	practice: "Practice",
} as const satisfies Record<RecordKind, string>;
export type RecordKind = "review" | "check" | "problem" | "feedback" | "item" | "practice";

export interface RecordRef {
	kind: RecordKind;
	id: string;
}

export type TraceSpanKind = "asked" | "queue" | "preparation" | "execution" | "run" | "delivery";

export const TRACE_SPAN_LABELS: Record<TraceSpanKind, string> = {
	asked: "Until asked",
	queue: "Queue",
	preparation: "Preparation",
	execution: "Execution",
	run: "Run",
	delivery: "To developer",
};
