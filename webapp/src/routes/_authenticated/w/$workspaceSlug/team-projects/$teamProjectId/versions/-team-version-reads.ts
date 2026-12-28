import { useInfiniteQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";

import {
	listTeamVersionsInfiniteOptions,
	listTeamVersionsInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewSummary, TeamVersion } from "@/api/types.gen";
import type {
	SubmittedVersionData,
	SubmittedVersionsState,
	VersionReview,
} from "@/areas/workspaces/team-place/SubmittedVersions";
import { keepsLastRead, type PanelState, panelState, readRetry } from "@/lib/panel-state";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";
import { useForgetReads } from "@/runtime/tanstack-query/use-forget-reads";

import {
	isAccessLost,
	TEAM_REVIEW_PAGE_SIZE,
	useEveryTeamReview,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** The team's reviews as the versions read them. */
interface TeamReviewsRead {
	reviews: readonly ReviewSummary[];
	/** The versions that were listed when every review was last read. */
	checked: ReadonlySet<string>;
	/** The last read of the reviews failed. */
	failed: boolean;
}

/** The version that a review read, or undefined when the server could not name it. */
function reviewedVersionId({ reviewedVersion }: ReviewSummary): string | undefined {
	return reviewedVersion?.kind === "SUBMITTED_VERSION" ? reviewedVersion.versionId : undefined;
}

/**
 * Where the review of one version stands. The newest review speaks for the version, and the link opens its newest
 * sealed one. "No review requested" needs every review of the team, read after the version was, and each with its
 * version's name: a review that is not loaded, or that names no version, can be the one of this version. A version that
 * is not `checked` waits for the next read of the reviews.
 */
function versionReview(
	versionId: string,
	{ reviews, checked, failed }: TeamReviewsRead,
): VersionReview {
	const own = reviews
		.filter((review) => reviewedVersionId(review) === versionId)
		.sort((a, b) => b.createdAt.getTime() - a.createdAt.getTime());
	const [newest] = own;
	if (newest !== undefined) {
		const sealed = own.find(({ sealedAt }) => sealedAt !== null);
		return {
			kind: "REVIEW",
			status: newest.status,
			open: sealed && { reviewId: sealed.id, isNewest: sealed === newest },
		};
	}
	if (!checked.has(versionId)) {
		return { kind: failed ? "UNKNOWN" : "LOADING" };
	}
	return reviews.every((review) => reviewedVersionId(review) !== undefined)
		? { kind: "NONE" }
		: { kind: "UNKNOWN" };
}

/**
 * Every version that the team submitted, with its review. The reviews are read after the versions, again when this page
 * opens, and again when a new version arrives after them, so that no version reads as not reviewed from an older read.
 */
export function useSubmittedVersions(
	workspaceSlug: string,
	teamProjectId: string,
	enabled: boolean,
): {
	state: SubmittedVersionsState;
	reviewsFailure: { error: unknown; pending: boolean; onRetry: () => void } | undefined;
	/** The last read of the reviews failed, and the versions show what the read before it answered. */
	stale: boolean;
	accessLost: boolean;
	/** The server accepted a request from this page to review the version. */
	onRequested: (versionId: string) => void;
} {
	const path = { workspaceSlug, teamProjectId };
	const versions = useInfiniteQuery({
		...listTeamVersionsInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	});
	const { hasNextPage, isFetching, isError, fetchNextPage } = versions;
	useEveryPage({ hasNextPage: enabled && hasNextPage, isFetching, isError, fetchNextPage });
	const versionsReady = enabled && versions.isSuccess && !hasNextPage;
	const history = useEveryTeamReview(workspaceSlug, teamProjectId, versionsReady, true);
	const listedIds = loadedPages(versions.data).flatMap(({ content }) =>
		content.map(({ versionId }) => versionId),
	);
	// A later read or its failure keeps what these versions show. Only a read of the reviews that ended after the read
	// of the versions adds one.
	const [checked, setChecked] = useState<ReadonlySet<string>>(() => new Set());
	const settled =
		versionsReady &&
		!isFetching &&
		history.isSuccess &&
		!history.isFetching &&
		!history.hasNextPage;
	const unchecked = settled && listedIds.some((versionId) => !checked.has(versionId));
	const behind = unchecked && history.dataUpdatedAt < versions.dataUpdatedAt;
	if (unchecked && !behind) {
		setChecked(new Set(listedIds));
	}
	const { refetch } = history;
	useEffect(() => {
		if (behind) {
			void refetch();
		}
	}, [behind, refetch]);
	// The versions whose review this page requested, until a read of the reviews after it.
	const [requested, setRequested] = useState<ReadonlyMap<string, number>>(() => new Map());
	const requestedSince = (versionId: string) =>
		history.dataUpdatedAt < (requested.get(versionId) ?? 0);
	const stale = versionsReady && checked.size > 0 && !history.hasNextPage && keepsLastRead(history);
	const failed = versionsReady && history.isError && !stale;
	const accessLost = [versions, history].some(
		(query) => query.isError && isAccessLost(query.error),
	);
	useForgetReads(accessLost, [listTeamVersionsInfiniteQueryKey({ path })]);
	const reviews: TeamReviewsRead = {
		reviews: loadedPages(history.data).flatMap((page) => page.content),
		// Without the reviews, such as after a refusal, no version is known to have none.
		checked: history.data === undefined ? new Set() : checked,
		failed: history.isError,
	};
	const reviewOf = (versionId: string): VersionReview => {
		if (failed) {
			return { kind: "UNKNOWN" };
		}
		if (requestedSince(versionId)) {
			return { kind: history.isError ? "UNKNOWN" : "LOADING" };
		}
		return versionReview(versionId, reviews);
	};
	const listed = (version: TeamVersion): SubmittedVersionData => ({
		versionId: version.versionId,
		number: version.number,
		title: version.title,
		submittedAt: version.submittedAt,
		available: version.available,
		review: reviewOf(version.versionId),
	});
	return {
		state: panelState(versions, (data): PanelState<{ versions: SubmittedVersionData[] }> =>
			hasNextPage
				? { status: "loading" }
				: {
						status: "ready",
						versions: loadedPages(data).flatMap((page) => page.content.map(listed)),
					},
		),
		reviewsFailure: failed ? { error: history.error, ...readRetry(history) } : undefined,
		stale,
		accessLost,
		onRequested: (versionId) => {
			// oxlint-disable-next-line no-restricted-properties -- scheduling: compared with the time of the last read, which the query reads from this clock
			const requestedAt = Date.now();
			setRequested((all) => new Map(all).set(versionId, requestedAt));
		},
	};
}
