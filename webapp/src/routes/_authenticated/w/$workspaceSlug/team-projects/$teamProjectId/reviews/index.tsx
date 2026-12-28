import { createFileRoute, Link, Navigate } from "@tanstack/react-router";

import { TeamThreadList } from "@/areas/workspaces/team-place/TeamThreadList";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageError } from "@/components/patterns/status/PageError";
import { pageHead } from "@/lib/page-title";

import {
	isAccessLost,
	isUuid,
	teamReviewListState,
	useTeamReviewHistory,
	useTeamMentorGate,
} from "./-team-review-reads";

/** Opens the team project's newest active or finished review. A project with none says so. */
export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/",
)({
	head: pageHead("Project reviews"),
	component: ProjectReviewsRoute,
});

function ProjectReviewsRoute() {
	const { workspaceSlug, teamProjectId } = Route.useParams();
	const gate = useTeamMentorGate(workspaceSlug);
	const valid = isUuid(teamProjectId);
	const history = useTeamReviewHistory(workspaceSlug, teamProjectId, valid && gate.status === "on");

	if (
		!valid ||
		gate.status === "off" ||
		(history.status === "error" && isAccessLost(history.error))
	) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}
	const state = teamReviewListState(history);
	const [newest] = state.status === "ready" ? state.threads : [];
	if (newest !== undefined) {
		return (
			<Navigate
				to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
				params={{ workspaceSlug, teamProjectId, reviewId: newest.reviewId }}
				replace
			/>
		);
	}
	return (
		<PageLayout>
			<PageHeader
				title="Project reviews"
				back={
					<PageBackLink
						render={
							<Link
								to="/w/$workspaceSlug/team-projects/$teamProjectId"
								params={{ workspaceSlug, teamProjectId }}
							/>
						}
					>
						Back to the team
					</PageBackLink>
				}
			/>
			<TeamThreadList
				state={state}
				threadLink={(thread) => (
					<Link
						to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
						params={{ workspaceSlug, teamProjectId, reviewId: thread.reviewId }}
					/>
				)}
			/>
		</PageLayout>
	);
}
