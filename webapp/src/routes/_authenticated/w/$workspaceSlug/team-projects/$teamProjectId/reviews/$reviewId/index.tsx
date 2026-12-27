import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	compareTeamReviewOptions,
	getTeamReviewOptions,
	listTeamReviewResultsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import {
	ProjectReviewPage,
	type ProjectObservationsState,
	type ProjectReviewState,
	REVIEW_HEADING_ID,
} from "@/areas/workspaces/team-place/ProjectReviewPage";
import { capturedElementKey } from "@/areas/workspaces/team-place/team-place-entries";
import { WithdrawTeamVersion } from "@/areas/workspaces/team-place/WithdrawTeamVersion";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

import {
	isNotFound,
	isUuid,
	projectComparison,
	projectObservation,
	teamReviewListState,
	TEAM_REVIEW_PAGE_SIZE,
	teamThread,
	useTeamDiscussion,
	useTeamMentorGate,
	useTeamReviewHistory,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";
import { useWithdrawVersion } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-withdraw-version";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/",
)({
	head: pageHead("Project review"),
	component: ProjectReviewRoute,
});

function ProjectReviewRoute() {
	const params = Route.useParams();
	const { workspaceSlug, teamProjectId, reviewId } = params;
	const hash = useLocation({ select: (location) => location.hash });
	const gate = useTeamMentorGate(workspaceSlug);
	const valid = isUuid(teamProjectId) && isUuid(reviewId);
	const enabled = valid && gate.status === "on";
	const path = { workspaceSlug, reviewId };
	const history = useTeamReviewHistory(workspaceSlug, teamProjectId, enabled);
	const detail = useQuery({ ...getTeamReviewOptions({ path }), enabled });
	const thread = detail.data === undefined ? undefined : teamThread(detail.data);
	// The review read is not scoped to the team project, so the address must name the review's own team.
	const ofThisTeam = detail.data?.audience.teamProjectId === teamProjectId.toLowerCase();
	const shown = enabled && ofThisTeam && thread?.contentState === "SHOWN";
	const results = useInfiniteQuery({
		...listTeamReviewResultsInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled: shown,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	});
	const { hasNextPage, isFetching, isError, fetchNextPage } = results;
	useEveryPage({ hasNextPage: shown && hasNextPage, isFetching, isError, fetchNextPage });
	const comparison = useQuery({ ...compareTeamReviewOptions({ path }), enabled: shown });
	// The server answers 404 once the reviewed version has ended, so an unavailable review reads no discussion.
	const { discussion, fetching: discussionFetching } = useTeamDiscussion(
		workspaceSlug,
		reviewId,
		shown,
	);

	const withdrawal = useWithdrawVersion(workspaceSlug, teamProjectId, reviewId);
	const unnamed = detail.data !== undefined && (!ofThisTeam || thread === undefined);
	// The version ended: the discussion read answers 404 for it too, and the page then shows not found. A refetch keeps
	// the cached messages, so the read's own state decides: until it settles, both panels stay loading, and
	// "Evidence no longer available" never shows beside a discussion that the page is about to replace.
	const evidenceGone = results.isError && problemStatusOf(results.error) === 410;
	const settling = evidenceGone && discussionFetching;
	const observations: ProjectObservationsState = evidenceGone
		? { status: settling ? "loading" : "gone" }
		: panelState(results, (data): ProjectObservationsState =>
				hasNextPage
					? { status: "loading" }
					: {
							status: "ready",
							observations: loadedPages(data).flatMap((page) =>
								page.content.map(projectObservation),
							),
						},
			);
	const refused =
		withdrawal.refused ||
		(history.status === "error" && isNotFound(history.error)) ||
		[detail, results].some((query) => query.isError && isNotFound(query.error)) ||
		// A disabled query keeps its last error, so a review that has become unavailable ignores an old 404.
		(shown && discussion.status === "error" && isNotFound(discussion.error));
	const hasObservationAnchors = shown && !refused && observations.status === "ready";
	useEffect(() => {
		// The router's first scroll can run before the observation's page arrives.
		if (hasObservationAnchors && hash.startsWith("observation-")) {
			document.getElementById(hash)?.scrollIntoView();
		}
	}, [hasObservationAnchors, hash]);

	if (!valid || gate.status === "off" || refused || unnamed) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}

	const state: ProjectReviewState =
		thread === undefined
			? panelState(detail, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					review: thread,
					observations,
					discussion: settling ? { status: "loading" } : discussion,
					coverageLink: (
						<Link
							to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage"
							params={params}
						/>
					),
					comparison: projectComparison(comparison),
				};

	return (
		<ProjectReviewPage
			state={state}
			anchorLink={(anchor) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId"
					params={{ workspaceSlug, teamProjectId, versionId: anchor.versionId }}
					search={{ element: capturedElementKey(anchor) }}
					// The version page scrolls to the cited place.
					resetScroll={false}
				/>
			)}
			withdraw={
				<WithdrawReviewedVersion key={reviewId} review={detail.data} withdrawal={withdrawal} />
			}
			versionsLink={
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId"
					params={{ workspaceSlug, teamProjectId }}
				/>
			}
			reviews={teamReviewListState(history)}
			reviewLink={(review) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
					params={{ workspaceSlug, teamProjectId, reviewId: review.reviewId }}
				/>
			)}
		/>
	);
}

function WithdrawReviewedVersion({
	review,
	withdrawal,
}: {
	review: ReviewDetail | undefined;
	withdrawal: ReturnType<typeof useWithdrawVersion>;
}) {
	const version = review?.reviewedVersion;
	// The page names only reviews of a submitted version, so it always has one here.
	if (version?.kind !== "SUBMITTED_VERSION") {
		return null;
	}
	return (
		<WithdrawTeamVersion
			versionNumber={version.number}
			pending={withdrawal.pending}
			error={withdrawal.error}
			onWithdraw={() => withdrawal.send(version.versionId)}
			headingId={REVIEW_HEADING_ID}
		/>
	);
}
