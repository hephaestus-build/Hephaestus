import { useQuery } from "@tanstack/react-query";

import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewComparison, ReviewDetail, ReviewResult, ReviewSummary } from "@/api/types.gen";
import type {
	ProjectChangesState,
	ProjectObservation,
} from "@/components/team-place/ProjectReviewPage";
import type { TeamThreadData } from "@/components/team-place/team-threads";
import { problemStatusOf } from "@/lib/problem-detail";

/** One page holds a January team's reviews and a review's observations: the server's largest page. */
export const TEAM_REVIEW_PAGE_SIZE = 100;

/** The ids in these addresses are UUIDs. Anything else is an unknown review, with no read sent. */
const UUID = /^[\da-f]{8}-[\da-f]{4}-[\da-f]{4}-[\da-f]{4}-[\da-f]{12}$/iu;

export function isUuid(value: string): boolean {
	return UUID.test(value);
}

/** A read that answered 404: the reader may not read it, or it does not exist. The page shows the same not-found view. */
export function isNotFound(error: unknown): boolean {
	return problemStatusOf(error) === 404;
}

/**
 * Whether the workspace's team mentoring is on. While it is off, the project review page answers as not found, so the
 * page does not say whether the team or the review exists.
 */
export function useTeamMentorGate(workspaceSlug: string) {
	const workspace = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	if (workspace.isPending) {
		return { status: "loading" } as const;
	}
	if (workspace.isError) {
		return isNotFound(workspace.error)
			? ({ status: "off" } as const)
			: ({
					status: "error",
					error: workspace.error,
					onRetry: () => {
						void workspace.refetch();
					},
				} as const);
	}
	return workspace.data.teamMentorEnabled
		? ({ status: "on" } as const)
		: ({ status: "off" } as const);
}

/**
 * A sealed review of the team's work as the page names it, or undefined for an open review. The wire content state
 * is an open string (SHOWN, HIDDEN, UNAVAILABLE, and later more): only SHOWN shows content, and every other value
 * reads as UNAVAILABLE, which names no cause. A team review reads a submitted version (ADR 0165), so a review of
 * another kind of version is no review that this page can name.
 */
export function teamThread(review: ReviewSummary | ReviewDetail): TeamThreadData | undefined {
	const version = review.reviewedVersion;
	if (review.sealedAt === null || version?.kind !== "SUBMITTED_VERSION") {
		return undefined;
	}
	const base = { reviewId: review.id, versionNumber: version.number, sealedAt: review.sealedAt };
	return review.contentState === "SHOWN"
		? { ...base, contentState: "SHOWN", itemTitle: review.item.title ?? review.item.label }
		: { ...base, contentState: "UNAVAILABLE" };
}

/** The team's sealed reviews, the latest seal first. Open reviews are dropped. */
export function sealedThreads(reviews: readonly ReviewSummary[]): TeamThreadData[] {
	return reviews
		.flatMap((review) => teamThread(review) ?? [])
		.sort((a, b) => b.sealedAt.getTime() - a.sealedAt.getTime());
}

export function projectObservation(result: ReviewResult): ProjectObservation {
	return {
		id: result.id,
		practiceName: result.practiceName,
		summary: result.summary,
		problems: result.problems.map(({ id, summary }) => ({ id, summary })),
	};
}

/** What changed since the baseline. Any comparison other than COMPARABLE shows no problem, and never why. */
export function projectChanges(comparison: ReviewComparison): ProjectChangesState {
	if (comparison.comparison === "FIRST_SCAN") {
		return { status: "first" };
	}
	if (comparison.comparison !== "COMPARABLE") {
		return { status: "not-comparable" };
	}
	return {
		status: "ready",
		changes: comparison.problems.flatMap(({ state, problem }) =>
			state === "UNCHANGED"
				? []
				: [
						{
							problemId: problem.id,
							change: state,
							practiceName: problem.practiceName,
							summary: problem.summary,
						},
					],
		),
		unchanged: comparison.problems.filter(({ state }) => state === "UNCHANGED").length,
	};
}
