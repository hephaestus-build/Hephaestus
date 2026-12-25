import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTraceContent,
	ReviewTraceFeedbackOnWork,
	ReviewTraceResult,
} from "@/api/types.gen";
import type {
	PlannedPractice,
	SharedStep,
} from "@/areas/reviews/practice-trace/PlannedPracticeList";
import { outcomeCounts } from "@/areas/reviews/practice-trace/review-saw";
import { practiceScriptRunSentence } from "@/areas/reviews/vocabulary/practice-script-run-status-defs";
import { definitionFor } from "@/components/common/status-def";
import {
	isActiveReview,
	REVIEW_PRACTICE_STATUS_DEFS,
	type REVIEW_STOP_REASON_SENTENCES,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { hasText } from "@/lib/text";

import { firstStartedAt } from "./job-utils";

export const NO_RECORD_OF_ITS_RUN = "This review has no record of its run.";
export const REUSED_OBSERVATION =
	"Nothing that this practice reads had changed, so this review kept what an earlier review observed.";

/**
 * The stop reasons that leave a practice without a result although its run may have begun, and that do
 * not say what became of the run. Any other reason either stands before a run, such as evidence that
 * could not be read, or says itself what ended it, such as a cancellation.
 */
const RUN_ENDED_REASONS: ReadonlySet<string> = new Set<keyof typeof REVIEW_STOP_REASON_SENTENCES>([
	"NOT_RUN",
	"TIMED_OUT",
	"DEADLINE",
	"EXECUTION_FAILED",
	"EXECUTION_INCOMPLETE",
	"PROCESSING_FAILED",
	"AUTHORITY_CHANGED",
	"LEGACY_FAILURE",
	"ERROR",
]);

type RunContext = Pick<ReviewDetail, "createdAt" | "kind" | "status" | "runtime">;

/** In a scan, such a practice runs once for each file. The review keeps one of those runs. */
export function readsManyFiles(
	review: Pick<ReviewDetail, "kind">,
	practice: Pick<ReviewPractice, "level">,
): boolean {
	return review.kind === "SCAN" && practice.level === "MEMBER";
}

/** What the list of a review says about one of its practices. */
export function plannedPractice(review: RunContext, practice: ReviewPractice): PlannedPractice {
	const { script } = practice;
	// One run of many would pass for the whole practice.
	const run = readsManyFiles(review, practice) ? null : script;
	return {
		practiceSlug: practice.practiceSlug,
		practiceName: practice.practiceName,
		status: practice.status,
		results: practice.results,
		reason: practiceReason(practice, review),
		calls: run?.reviewModelCalls ?? null,
		startedMs:
			run === null || run.startedAt === null ? null : msBetween(review.createdAt, run.startedAt),
		durationMs: run?.durationMs ?? null,
	};
}

function practiceReason(practice: ReviewPractice, review: RunContext): string | null {
	if (reusedEverything(practice)) {
		return REUSED_OBSERVATION;
	}
	const own = hasText(practice.reason)
		? (reviewReasonSentence(practice.reason) ?? practice.reason)
		: undefined;
	const said = [own, runSentence(practice, review, own !== undefined)].filter(
		(sentence) => sentence !== undefined,
	);
	return said.length === 0 ? null : said.join(" ");
}

/** How the run of a practice went, where neither its status nor its own reason says it. */
function runSentence(
	practice: ReviewPractice,
	review: RunContext,
	hasReason: boolean,
): string | undefined {
	const { script, status } = practice;
	const ended = !isActiveReview(review.status);
	if (script?.status === "FAILED") {
		return practiceScriptRunSentence(script);
	}
	// While the review runs, no end of a script is on record yet.
	if (ended && (script?.status === "NOT_FINISHED" || script?.status === "NOT_REACHED")) {
		return practiceScriptRunSentence(script);
	}
	if (ended && lostItsRun(practice, review)) {
		return NO_RECORD_OF_ITS_RUN;
	}
	if (hasReason || status === "DONE") {
		return undefined;
	}
	if (script?.status === "OK" || script?.status === "WITHHELD") {
		return practiceScriptRunSentence(script);
	}
	if (status === "WITHHELD") {
		return undefined;
	}
	return ended
		? NO_RECORD_OF_ITS_RUN
		: definitionFor(REVIEW_PRACTICE_STATUS_DEFS, status).description;
}

/**
 * Such a practice needs no run. The end of a scan withholds it all the same, as one that the review did
 * not reach, so neither its status nor its reason says what became of it.
 */
function reusedEverything({ itemCounts, results }: ReviewPractice): boolean {
	return results !== null && itemCounts.reused > 0 && itemCounts.reused === itemCounts.listed;
}

/**
 * The end of a review closes each practice that is still open: withheld for the reason why the review
 * stopped, or done, in a scan. Neither says that nobody knows how its run went.
 */
function lostItsRun(
	{ script, status, reason, results, itemCounts }: ReviewPractice,
	review: RunContext,
) {
	if (script !== null) {
		return false;
	}
	if (status === "DONE") {
		return (
			!hasText(reason) &&
			results !== null &&
			outcomeCounts({ results }).length === 0 &&
			itemCounts.notReviewed > 0
		);
	}
	const started =
		review.runtime === null ||
		review.runtime.jobs.some((job) => job.attempt > 0 || job.startedAt !== null);
	return status === "WITHHELD" && started && hasText(reason) && RUN_ENDED_REASONS.has(reason);
}

/** A review that waits for its next attempt has started before, and that start is gone. */
export function neverStarted(review: Pick<ReviewDetail, "status" | "runtime">): boolean {
	return (
		review.status === "QUEUED" &&
		(review.runtime?.jobs ?? []).every((job) => job.attempt === 0 && job.startedAt === null)
	);
}

/** The time before the first practice could run, while the first start is still known. */
export function waitToStart(
	review: Pick<ReviewDetail, "createdAt" | "status" | "runtime">,
): SharedStep[] {
	const jobs = review.runtime?.jobs ?? [];
	const started = firstStartedAt(jobs);
	if (started === undefined && !neverStarted(review)) {
		return [];
	}
	return [
		{
			label: "Wait to start",
			startedMs: 0,
			durationMs: started === undefined ? null : msBetween(review.createdAt, started),
		},
	];
}

/** From the request to the end, or to `now` while the review runs. */
export function reviewElapsedMs(
	review: Pick<ReviewDetail, "createdAt" | "completedAt">,
	now: number,
): number {
	return Math.max(0, (review.completedAt?.getTime() ?? now) - review.createdAt.getTime());
}

function msBetween(from: Date, to: Date): number {
	return Math.max(0, to.getTime() - from.getTime());
}

/** One observation, and the feedback that rests on it. */
export interface TracedObservation {
	result: ReviewTraceResult;
	onWork: ReviewTraceFeedbackOnWork[];
	onPracticePage: boolean;
}

export function hasOneObservation({ results }: Pick<ReviewPractice, "results">): boolean {
	const counts = results === null ? [] : outcomeCounts({ results });
	return counts.length === 1 && counts[0]?.n === 1;
}

/**
 * The only observation of a practice, or undefined where it has none or several. Several stand as
 * counts, and the counts open them.
 */
export function onlyObservation(
	content: ReviewTraceContent,
	{ practiceSlug, results }: Pick<ReviewPractice, "practiceSlug" | "results">,
): TracedObservation | undefined {
	const result = content.results.shown.find((shown) => shown.practiceSlug === practiceSlug);
	if (result === undefined || !hasOneObservation({ results })) {
		return undefined;
	}
	return {
		result,
		onWork: content.feedback.onWork.filter(({ resultIds }) => resultIds.includes(result.id)),
		onPracticePage: content.feedback.onPracticePage.some(({ resultIds }) =>
			resultIds.includes(result.id),
		),
	};
}
