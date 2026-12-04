import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";

import {
	getTeamReviewOptions,
	listTeamReviewResultsOptions,
} from "@/api/@tanstack/react-query.gen";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import {
	ProjectReviewPage,
	type ProjectObservationsState,
	type ProjectReviewState,
} from "@/components/team-place/ProjectReviewPage";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";

import {
	isNotFound,
	isUuid,
	projectObservation,
	teamReviewListState,
	TEAM_REVIEW_PAGE_SIZE,
	teamThread,
	useTeamMentorGate,
	useTeamReviewHistory,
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
	const history = useTeamReviewHistory(workspaceSlug, teamProjectId, enabled);
	const detail = useQuery({ ...getTeamReviewOptions({ path }), enabled });
	const thread = detail.data === undefined ? undefined : teamThread(detail.data);
	// The review read is not scoped to the team project, so the address must name the review's own team.
	const ofThisTeam = detail.data?.audience.teamProjectId === teamProjectId.toLowerCase();
	const shown = enabled && ofThisTeam && thread?.contentState === "SHOWN";
	const results = useQuery({
		...listTeamReviewResultsOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled: shown,
	});
	const refused =
		(history.status === "error" && isNotFound(history.error)) ||
		[detail, results].some((query) => query.isError && isNotFound(query.error));
	const unnamed = detail.data !== undefined && (!ofThisTeam || thread === undefined);
	if (!valid || gate.status === "off" || refused || unnamed) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}

	const observations: ProjectObservationsState =
		results.isError && problemStatusOf(results.error) === 410
			? { status: "gone" }
			: panelState(results, (page) => ({
					status: "ready" as const,
					observations: page.content.map(projectObservation),
					more: page.nextCursor !== undefined,
				}));
	const state: ProjectReviewState =
		thread === undefined
			? panelState(detail, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					review: thread,
					observations,
				};

	return (
		<ProjectReviewPage
			state={state}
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
