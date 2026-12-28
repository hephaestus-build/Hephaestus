import {
	type InfiniteData,
	type UseQueryResult,
	useInfiniteQuery,
	useQuery,
} from "@tanstack/react-query";
import type { ReactElement } from "react";

import {
	getTeamDiscussionInfiniteOptions,
	getWorkspaceOptions,
	listTeamReviewsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	CursorPageDtoReviewSummary,
	ReviewAnchor,
	ReviewComparison,
	ReviewDetail,
	ReviewResult,
	ReviewSummary,
} from "@/api/types.gen";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import type { ProjectComparisonState } from "@/areas/workspaces/team-place/ProjectReviewComparison";
import type {
	ProjectDiscussionState,
	ProjectObservation,
} from "@/areas/workspaces/team-place/ProjectReviewPage";
import type { TeamCitation } from "@/areas/workspaces/team-place/team-place-entries";
import {
	newestFirst,
	type SelectedTeamReview,
	type TeamThreadData,
} from "@/areas/workspaces/team-place/team-threads";
import type { TeamThreadListState } from "@/areas/workspaces/team-place/TeamThreadList";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import {
	keepsLastRead,
	lastReadState,
	type PanelState,
	panelState,
	readInFlight,
} from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The largest page the server accepts. */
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

/** Whether a read says that this person can no longer open it: 404 without the team, 403 without the workspace. */
export function isAccessLost(error: unknown): boolean {
	return isNotFound(error) || problemStatusOf(error) === 403;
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
		return isAccessLost(workspace.error)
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

type TeamReviewHistory = PanelState<{ reviews: ReviewSummary[]; stale: boolean }>;

/** Every review of the team, page by page. `always` reads them again when the page opens, whatever the cache holds. */
export function useEveryTeamReview(
	workspaceSlug: string,
	teamProjectId: string,
	enabled: boolean,
	always = false,
) {
	const path = { workspaceSlug, teamProjectId };
	const options = listTeamReviewsInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } });
	const history = useInfiniteQuery({
		...options,
		enabled,
		refetchInterval: reviewRefetchInterval((data: InfiniteData<CursorPageDtoReviewSummary>) =>
			loadedPages(data).some(({ content }) => content.some(({ status }) => isActiveReview(status))),
		),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		...(always && { staleTime: 0 }),
	});
	useQueryReadRefusal(options.queryKey, history.isError, history.error);
	const { hasNextPage, isFetching, isError, fetchNextPage } = history;
	useEveryPage({ hasNextPage: enabled && hasNextPage, isFetching, isError, fetchNextPage });
	return history;
}

export function useTeamReviewHistory(
	workspaceSlug: string,
	teamProjectId: string,
	enabled: boolean,
): TeamReviewHistory {
	const history = useEveryTeamReview(workspaceSlug, teamProjectId, enabled);
	return lastReadState(history, (data): TeamReviewHistory =>
		history.hasNextPage
			? { status: "loading" }
			: {
					status: "ready",
					reviews: loadedPages(data).flatMap((page) => page.content),
					stale: keepsLastRead(history),
				},
	);
}

export function selectedTeamReview(review: ReviewDetail): SelectedTeamReview | undefined {
	const version = review.reviewedVersion;
	if (
		version?.kind === "SUBMITTED_VERSION" &&
		review.sealedAt === null &&
		!isActiveReview(review.status)
	) {
		return { contentState: "ENDED", reviewId: review.id, versionNumber: version.number };
	}
	return teamThread(review);
}

/**
 * A review of the team’s submitted work. The wire content state
 * is an open string (SHOWN, HIDDEN, UNAVAILABLE, and later more): only SHOWN shows content, and every other value
 * reads as UNAVAILABLE, which names no cause. A team review reads a submitted version (ADR 0165), so a review of
 * another kind of version is no review that this page can name.
 */
export function teamThread(review: ReviewSummary | ReviewDetail): TeamThreadData | undefined {
	const version = review.reviewedVersion;
	if (version?.kind !== "SUBMITTED_VERSION") {
		return undefined;
	}
	if (isActiveReview(review.status)) {
		return {
			reviewId: review.id,
			versionNumber: version.number,
			contentState: "OPEN",
			createdAt: review.createdAt,
			status: review.status,
			itemTitle: review.contentState === "SHOWN" ? review.item.title : undefined,
			live: "live" in review ? review.live : undefined,
		};
	}
	if (review.sealedAt === null) {
		return undefined;
	}
	const base = { reviewId: review.id, versionNumber: version.number, sealedAt: review.sealedAt };
	return review.contentState === "SHOWN"
		? { ...base, contentState: "SHOWN", itemTitle: review.item.title }
		: { ...base, contentState: "UNAVAILABLE" };
}

/** The team's reviews, with active reviews first. */
function reviewThreads(reviews: readonly ReviewSummary[]): TeamThreadData[] {
	return reviews.flatMap((review) => teamThread(review) ?? []).sort(newestFirst);
}

export function teamReviewListState(history: TeamReviewHistory): TeamThreadListState {
	switch (history.status) {
		case "loading": {
			return { status: "loading", rows: 3 };
		}
		case "error": {
			return history;
		}
		case "ready": {
			return { status: "ready", threads: reviewThreads(history.reviews) };
		}
	}
}

/**
 * The review's discussion, every page of it, oldest first, and whether a read of it is running. The server redacts what
 * this reader may not read, so the page maps what arrives and filters nothing by itself. A refetch keeps the cached
 * messages as `ready`, so `fetching` says that the discussion may still change. A retry that waits for the tab to
 * regain focus is paused, not fetching, and still counts.
 */
export function useTeamDiscussion(
	workspaceSlug: string,
	reviewId: string,
	enabled: boolean,
): { discussion: ProjectDiscussionState; fetching: boolean } {
	const path = { workspaceSlug, reviewId };
	const discussion = useInfiniteQuery({
		...getTeamDiscussionInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: ({ entries }) => nextCursorOf(entries),
	});
	const { hasNextPage, isFetching, isError, fetchNextPage } = discussion;
	useEveryPage({ hasNextPage: enabled && hasNextPage, isFetching, isError, fetchNextPage });

	return {
		fetching: enabled && readInFlight(discussion),
		discussion: panelState(discussion, (data): ProjectDiscussionState =>
			hasNextPage
				? { status: "loading" }
				: {
						status: "ready",
						entries: loadedPages(data).flatMap(({ entries }) => entries.content),
					},
		),
	};
}

/**
 * One cited place. The server sends a null label for an element that is not available, and a null snapshot only with
 * it. A null on either field reads as unavailable, so a place never shows a former label.
 */
function citation(observationId: string, anchor: ReviewAnchor): TeamCitation {
	const { versionId, snapshotId, elementId, label, versionNumber } = anchor;
	if (label === null || snapshotId === null) {
		return { observationId, available: false };
	}
	return {
		observationId,
		available: true,
		anchor: { versionId, snapshotId, elementId, label, versionSequence: versionNumber },
	};
}

export function projectObservation(result: ReviewResult): ProjectObservation {
	return {
		id: result.id,
		practiceName: result.practiceName,
		summary: result.summary,
		withheld: result.withheld,
		notRead: result.notRead,
		problems: result.problems.map(({ id, summary }) => ({ id, summary })),
		citations: result.anchors.map((anchor) => citation(result.id, anchor)),
	};
}

/** What the comparison shows for a problem whose evidence the reader may not see. */
const HIDDEN_SUMMARY = "Details hidden";

/**
 * The comparison with the last review as the page names it. Only COMPARABLE and MIXED carry problem changes, and
 * FIRST_REVIEW says there is nothing earlier. Every other value, a known one or a later one, reads as not
 * comparable and names no cause, and so does a 404: the review loaded, so the page stays.
 */
export function projectComparison(
	query: UseQueryResult<ReviewComparison, unknown>,
	reviewLink: (id: string) => ReactElement,
): ProjectComparisonState {
	if (query.isError && isNotFound(query.error)) {
		return { status: "ready", kind: "unavailable" };
	}
	return panelState(
		query,
		({ comparison, problems, reviewId, baselineReviewId }): ProjectComparisonState => {
			if (
				baselineReviewId !== null &&
				baselineReviewId !== "" &&
				(comparison === "COMPARABLE" || comparison === "MIXED")
			) {
				return {
					status: "ready",
					kind: "changes",
					partial: comparison === "MIXED",
					earlierReviewLink: reviewLink(baselineReviewId),
					currentReviewLink: reviewLink(reviewId),
					changes: problems.map(({ problem, state, checkChanged }) => ({
						id: problem.id,
						practiceName: problem.practiceName,
						// The server words a hidden summary itself; the page uses its own fixed line.
						summary: problem.evidenceHidden ? HIDDEN_SUMMARY : problem.summary,
						state: state === "ABSENT" && checkChanged ? "WORK_AND_CHECK_CHANGED" : state,
					})),
				};
			}
			if (comparison === "FIRST_REVIEW") {
				return { status: "ready", kind: "first" };
			}
			return { status: "ready", kind: "unavailable" };
		},
	);
}
