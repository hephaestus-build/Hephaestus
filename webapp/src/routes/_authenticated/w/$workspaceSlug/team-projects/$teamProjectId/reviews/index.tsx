import { createFileRoute, Link, Navigate } from "@tanstack/react-router";

import { TeamThreadList } from "@/areas/workspaces/team-place/TeamThreadList";
import { PageError } from "@/components/common/PageError";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { pageHead } from "@/lib/page-title";

import {
	isNotFound,
	isUuid,
	teamReviewListState,
	useTeamReviewHistory,
	useTeamMentorGate,
} from "./-team-review-reads";

/** Opens the team project's newest sealed review. A project with none says so. */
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
		(history.status === "error" && isNotFound(history.error))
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
		<StandardPageSurface>
			<PageLayout>
				<PageHeader title="Project reviews" />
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
		</StandardPageSurface>
	);
}
