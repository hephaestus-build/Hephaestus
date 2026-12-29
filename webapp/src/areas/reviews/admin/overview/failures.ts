import type { ReviewOverview, WorkspaceRunDay } from "@/api/types.gen";

export const RUN_FAILURES: ReadonlySet<string> = new Set([
	"FAILED",
	"ATTEMPTS_EXHAUSTED",
	"NOT_STARTED",
	"DEADLINE",
]);

interface Failures {
	failed: number;
	total: number;
	/** Those of the current UTC day. */
	today: number;
}

const DAY_MS = 86_400_000;

function sinceToday({ to }: ReviewOverview) {
	// The period ends now, or at the first instant that it leaves out.
	return Math.floor((to.getTime() - 1) / DAY_MS) * DAY_MS;
}

/** Weeks and months have no count for a day, so `today` stays zero there. */
export function reviewFailures(overview: ReviewOverview): Failures {
	const today = overview.buckets.filter(({ start }) => start.getTime() >= sinceToday(overview));
	const daily = overview.bucket === "DAY" || overview.bucket === "HOUR";
	return {
		failed: overview.reviews.failed ?? 0,
		total: overview.buckets.reduce((total, { reviews }) => total + (reviews ?? 0), 0),
		today: daily
			? today.reduce((total, { breakdown }) => total + (breakdown?.reviews?.FAILED ?? 0), 0)
			: 0,
	};
}

const amount = (rows: readonly WorkspaceRunDay[]) =>
	rows.reduce((total, row) => total + row.amount, 0);

export function mentoringFailures(
	rows: readonly WorkspaceRunDay[],
	overview: ReviewOverview,
): Failures {
	const failed = rows.filter(({ outcome }) => outcome !== undefined && RUN_FAILURES.has(outcome));
	return {
		failed: amount(failed),
		total: amount(rows),
		today: amount(failed.filter(({ day }) => day.getTime() >= sinceToday(overview))),
	};
}

/** Failures from today, or at least three that are clearly more often than in the period before. */
export function needsALook(now: Failures, before: Failures | undefined) {
	if (now.today > 0) {
		return true;
	}
	if (!before || before.total === 0 || now.total === 0 || now.failed < 3) {
		return false;
	}
	return now.failed / now.total > (1.5 * before.failed) / before.total;
}
