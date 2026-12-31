import type { ReviewJob } from "@/api/types.gen";
import { asDate } from "@/lib/dates";
import { ITEM_KIND } from "@/lib/item-kinds";

export const REVIEWABLE_ON_DEMAND: ReadonlySet<string> = new Set([
	ITEM_KIND.pullRequest,
	ITEM_KIND.issue,
]);

/** The last recorded worker invocation ended; later work of the review is not known here. */
export function invocationCompletedAt(
	jobs: readonly Pick<ReviewJob, "status" | "completedAt">[],
): Date | undefined {
	if (
		jobs.length === 0 ||
		jobs.some((job) => job.status === "QUEUED" || job.status === "RUNNING")
	) {
		return undefined;
	}
	const completed = jobs.map((job) => asDate(job.completedAt)).filter((at) => at !== undefined);
	return completed.length === jobs.length
		? new Date(Math.max(...completed.map((at) => at.getTime())))
		: undefined;
}

/**
 * When the review's first attempt started. A review from before Hephaestus kept that time has only the
 * starts of its jobs. Attempts count from 0, and a later attempt reuses its job and replaces the job's
 * start, so there the first start is gone once any job is past its first attempt.
 */
export function firstStartedAt(
	runtime:
		| {
				firstStartedAt: Date | null;
				jobs: readonly Pick<ReviewJob, "attempt" | "startedAt">[];
		  }
		| null
		| undefined,
): Date | undefined {
	const kept = asDate(runtime?.firstStartedAt);
	if (kept !== undefined) {
		return kept;
	}
	const jobs = runtime?.jobs ?? [];
	if (jobs.some((job) => job.attempt > 0)) {
		return undefined;
	}
	const started = jobs.map((job) => asDate(job.startedAt)).filter((at) => at !== undefined);
	return started.length === 0
		? undefined
		: new Date(Math.min(...started.map((at) => at.getTime())));
}

/**
 * The latest attempt, counted from 1, of a review carried by one job that went past its first.
 * The job's attempt is the slot it reached, not how many times it ran, and several jobs share no one
 * latest attempt.
 */
export function latestAttempt(jobs: readonly Pick<ReviewJob, "attempt">[]): number | undefined {
	const [only] = jobs;
	return jobs.length === 1 && only !== undefined && only.attempt > 0 ? only.attempt + 1 : undefined;
}
