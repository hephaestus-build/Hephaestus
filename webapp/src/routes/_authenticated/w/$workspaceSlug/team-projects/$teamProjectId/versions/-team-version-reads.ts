import { useInfiniteQuery } from "@tanstack/react-query";

import { listTeamVersionsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewSummary, TeamVersion } from "@/api/types.gen";
import type {
	SubmittedVersionData,
	SubmittedVersionsState,
	VersionReview,
} from "@/areas/workspaces/team-place/SubmittedVersions";
import { type PanelState, panelState, readRetry } from "@/components/common/panel-state";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

import {
	TEAM_REVIEW_PAGE_SIZE,
	useEveryTeamReview,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** The team's reviews as the versions read them. `settled`: every page is in, and no read of them runs or failed. */
export interface TeamReviewsRead {
	reviews: readonly ReviewSummary[];
	settled: boolean;
	failed: boolean;
}

/** The version that a review read, or undefined when the server could not name it. */
function reviewedVersionId({ reviewedVersion }: ReviewSummary): string | undefined {
	return reviewedVersion?.kind === "SUBMITTED_VERSION" ? reviewedVersion.versionId : undefined;
}

/**
 * Where the review of one version stands. The newest review speaks for the version, and the link opens its newest
 * sealed one. "No review requested" needs every review of the team, read after the version was, and each with its
 * version's name: a review that is not loaded, or that names no version, can be the one of this version.
 */
export function versionReview(
	versionId: string,
	{ reviews, settled, failed }: TeamReviewsRead,
): VersionReview {
	const own = reviews
		.filter((review) => reviewedVersionId(review) === versionId)
		.sort((a, b) => b.createdAt.getTime() - a.createdAt.getTime());
	const [newest] = own;
	if (failed) {
		return { kind: "UNKNOWN" };
	}
	if (newest !== undefined) {
		const sealed = own.find(({ sealedAt }) => sealedAt !== null);
		return {
			kind: "REVIEW",
			status: newest.status,
			open: sealed && { reviewId: sealed.id, isNewest: sealed === newest },
		};
	}
	if (!settled) {
		return { kind: "LOADING" };
	}
	return reviews.every((review) => reviewedVersionId(review) !== undefined)
		? { kind: "NONE" }
		: { kind: "UNKNOWN" };
}

/**
 * Every version that the team submitted, with its review. The reviews are read after the versions, and again when this
 * page opens, so that a listed version does not read as not reviewed from an older read of the reviews.
 */
export function useSubmittedVersions(
	workspaceSlug: string,
	teamProjectId: string,
	enabled: boolean,
): {
	state: SubmittedVersionsState;
	reviewsFailure: { error: unknown; pending: boolean; onRetry: () => void } | undefined;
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
	const failed = versionsReady && history.isError;
	const read: TeamReviewsRead = {
		reviews: loadedPages(history.data).flatMap((page) => page.content),
		settled: history.isSuccess && !history.isFetching && !history.hasNextPage && !isFetching,
		failed,
	};
	const listed = (version: TeamVersion): SubmittedVersionData => ({
		versionId: version.versionId,
		number: version.number,
		title: version.title,
		submittedAt: version.submittedAt,
		available: version.available,
		review: versionReview(version.versionId, read),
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
	};
}
