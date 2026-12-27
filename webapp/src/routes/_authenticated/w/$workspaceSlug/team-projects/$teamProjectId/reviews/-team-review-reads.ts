import { type UseQueryResult, useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getTeamDiscussionInfiniteOptions,
	getWorkspaceOptions,
	listTeamReviewsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	ReviewAnchor,
	ReviewComparison,
	ReviewDetail,
	ReviewResult,
	ReviewSummary,
	TeamDiscussion,
	TeamEntry,
} from "@/api/types.gen";
import type { ProjectComparisonState } from "@/areas/workspaces/team-place/ProjectReviewComparison";
import type {
	ProjectDiscussionState,
	ProjectObservation,
} from "@/areas/workspaces/team-place/ProjectReviewPage";
import type { TeamCitation, TeamEntryData } from "@/areas/workspaces/team-place/team-place-entries";
import type { TeamThreadData } from "@/areas/workspaces/team-place/team-threads";
import type { TeamThreadListState } from "@/areas/workspaces/team-place/TeamThreadList";
import { type PanelState, panelState, readInFlight } from "@/components/common/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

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

type TeamReviewHistory = PanelState<{ reviews: ReviewSummary[] }>;

/** Every review of the team, page by page. `always` reads them again when the page opens, whatever the cache holds. */
export function useEveryTeamReview(
	workspaceSlug: string,
	teamProjectId: string,
	enabled: boolean,
	always = false,
) {
	const path = { workspaceSlug, teamProjectId };
	const history = useInfiniteQuery({
		...listTeamReviewsInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		...(always && { staleTime: 0 }),
	});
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
	return panelState(history, (data): TeamReviewHistory =>
		history.hasNextPage
			? { status: "loading" }
			: { status: "ready", reviews: loadedPages(data).flatMap((page) => page.content) },
	);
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
		? { ...base, contentState: "SHOWN", itemTitle: review.item.title }
		: { ...base, contentState: "UNAVAILABLE" };
}

/** The team's sealed reviews, the latest seal first. Open reviews are dropped. */
function sealedThreads(reviews: readonly ReviewSummary[]): TeamThreadData[] {
	return reviews
		.flatMap((review) => teamThread(review) ?? [])
		.sort((a, b) => b.sealedAt.getTime() - a.sealedAt.getTime());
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
			return { status: "ready", threads: sealedThreads(history.reviews) };
		}
	}
}

/**
 * One message of the discussion as the page names it. The wire entry is flat: `kind` says which of `member` and
 * `mentor` is present. An entry where they disagree has no message that the page can name, so it is skipped. Neither
 * does a member's message that is not deleted but has no author or no words.
 */
export function teamDiscussionEntry(entry: TeamEntry): TeamEntryData | undefined {
	const { id, createdAt, member, mentor } = entry;
	if (entry.kind === "MEMBER") {
		if (member === undefined || mentor !== undefined) {
			return undefined;
		}
		// A deleted message keeps only its place: whatever else the wire carries is never shown.
		if (member.deleted) {
			return { kind: "MEMBER", message: { id, createdAt, deleted: true } };
		}
		const { author, text, answerState } = member;
		return author === undefined || text === undefined
			? undefined
			: { kind: "MEMBER", message: { id, createdAt, deleted: false, author, text, answerState } };
	}
	if (mentor === undefined || member !== undefined) {
		return undefined;
	}
	return { kind: "MENTOR", message: { id, createdAt, kind: entry.kind, ...mentor } };
}

/** How often the discussion reads again while a question waits for Hephaestus's answer. */
export const WAITING_QUESTION_REFRESH_MS = 10_000;

/** A question in these pages still waits for its answer, which arrives in the discussion. */
function waitsForAnswer(pages: readonly TeamDiscussion[] | undefined): boolean {
	return (pages ?? []).some(({ entries }) =>
		entries.content.some(({ member }) => member?.answerState === "WAITING"),
	);
}

/**
 * The review's discussion, every page of it, oldest first, and whether a read of it is running. The server redacts what
 * this reader may not read, so the page maps what arrives and filters nothing by itself. A refetch keeps the cached
 * messages as `ready`, so `fetching` says that the discussion may still change. A retry that waits for the tab to
 * regain focus is paused, not fetching, and still counts. `open`: the review has a discussion, so a member can ask in
 * it. While a question waits, the discussion reads again until its answer is there.
 */
export function useTeamDiscussion(
	workspaceSlug: string,
	reviewId: string,
	enabled: boolean,
): { discussion: ProjectDiscussionState; fetching: boolean; open: boolean } {
	const path = { workspaceSlug, reviewId };
	const discussion = useInfiniteQuery({
		...getTeamDiscussionInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: ({ entries }) => nextCursorOf(entries),
		refetchInterval: (query) =>
			waitsForAnswer(query.state.data?.pages) ? WAITING_QUESTION_REFRESH_MS : false,
	});
	const { hasNextPage, isFetching, isError, fetchNextPage } = discussion;
	useEveryPage({ hasNextPage: enabled && hasNextPage, isFetching, isError, fetchNextPage });

	return {
		fetching: enabled && readInFlight(discussion),
		open: discussion.data?.pages[0]?.threadId !== undefined,
		discussion: panelState(discussion, (data): ProjectDiscussionState =>
			hasNextPage
				? { status: "loading" }
				: {
						status: "ready",
						entries: loadedPages(data).flatMap(({ entries }) =>
							entries.content.flatMap((entry) => teamDiscussionEntry(entry) ?? []),
						),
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
): ProjectComparisonState {
	if (query.isError && isNotFound(query.error)) {
		return { status: "ready", kind: "unavailable" };
	}
	return panelState(query, ({ comparison, problems }): ProjectComparisonState => {
		if (comparison === "COMPARABLE" || comparison === "MIXED") {
			return {
				status: "ready",
				kind: "changes",
				partial: comparison === "MIXED",
				changes: problems.map(({ problem, state }) => ({
					id: problem.id,
					practiceName: problem.practiceName,
					// The server words a hidden summary itself; the page uses its own fixed line.
					summary: problem.evidenceHidden ? HIDDEN_SUMMARY : problem.summary,
					state,
				})),
			};
		}
		if (comparison === "FIRST_REVIEW") {
			return { status: "ready", kind: "first" };
		}
		return { status: "ready", kind: "unavailable" };
	});
}
