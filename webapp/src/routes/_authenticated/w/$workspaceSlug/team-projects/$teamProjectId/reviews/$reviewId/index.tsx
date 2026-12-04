import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";

import {
	compareTeamReviewOptions,
	getTeamReviewOptions,
	listTeamReviewResultsOptions,
	listTeamReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import {
	ProjectReviewPage,
	type ProjectChangesState,
	type ProjectObservationsState,
	type ProjectReviewState,
} from "@/components/team-place/ProjectReviewPage";
import type { TeamThreadListState } from "@/components/team-place/TeamThreadList";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";

import {
	isNotFound,
	isUuid,
	projectChanges,
	projectObservation,
	sealedThreads,
	TEAM_REVIEW_PAGE_SIZE,
	teamThread,
	useTeamMentorGate,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/",
)({
	head: pageHead("Project review"),
	component: ProjectReviewRoute,
});

function ProjectReviewRoute() {
	const { workspaceSlug, teamProjectId, reviewId } = Route.useParams();
	const gate = useTeamMentorGate(workspaceSlug);
	const valid = isUuid(teamProjectId) && isUuid(reviewId);
	const enabled = valid && gate.status === "on";
	const path = { workspaceSlug, reviewId };
	const list = useQuery({
		...listTeamReviewsOptions({
			path: { workspaceSlug, teamProjectId },
			query: { size: TEAM_REVIEW_PAGE_SIZE },
		}),
		enabled,
	});
	const detail = useQuery({ ...getTeamReviewOptions({ path }), enabled });
	const thread = detail.data === undefined ? undefined : teamThread(detail.data);
	// The review read is not scoped to the team project, so the address must name the review's own team.
	const ofThisTeam = detail.data?.audience.teamProjectId === teamProjectId.toLowerCase();
	const shown = enabled && ofThisTeam && thread?.contentState === "SHOWN";
	const results = useQuery({
		...listTeamReviewResultsOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled: shown,
	});
	const baseline = detail.data?.change?.baselineReviewId;
	const compare = useQuery({
		...compareTeamReviewOptions({ path, query: { baseline: baseline ?? "" } }),
		enabled: shown && baseline !== undefined,
	});

	const refused = [list, detail, results, compare].some(
		(query) => query.isError && isNotFound(query.error),
	);
	const unnamed = detail.data !== undefined && (!ofThisTeam || thread === undefined);
	if (!valid || gate.status === "off" || refused || unnamed) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}

	const listState = panelState(list, (page) => ({
		status: "ready" as const,
		threads: sealedThreads(page.content),
	}));
	const reviews: TeamThreadListState =
		listState.status === "loading" ? { status: "loading", rows: 3 } : listState;
	const observations: ProjectObservationsState =
		results.isError && problemStatusOf(results.error) === 410
			? { status: "gone" }
			: panelState(results, (page) => ({
					status: "ready" as const,
					observations: page.content.map(projectObservation),
					more: page.nextCursor !== undefined,
				}));
	const changes: ProjectChangesState =
		baseline === undefined ? { status: "first" } : panelState(compare, projectChanges);
	const state: ProjectReviewState =
		thread === undefined
			? panelState(detail, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					review: thread,
					observations,
					changes,
					coverageLink: (
						<Link
							to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage"
							params={{ workspaceSlug, teamProjectId, reviewId }}
						/>
					),
				};

	return (
		<ProjectReviewPage
			state={state}
			reviews={reviews}
			reviewLink={(review) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
					params={{ workspaceSlug, teamProjectId, reviewId: review.reviewId }}
				/>
			)}
		/>
	);
}
