import type { ReviewWorkflow } from "@/api/types.gen";
import { type Check, isOpen, type LiveReviewData } from "./shared/live-review";

export type ReviewState = LiveReviewData["state"];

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

/** The workflows that ended without an answer to each of their questions. */
export function unansweredWorkflows(workflows: readonly ReviewWorkflow[]) {
	return workflows.filter(({ state, reason }) => state === "WITHHELD" || reason !== undefined)
		.length;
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
