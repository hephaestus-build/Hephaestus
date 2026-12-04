import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, Navigate } from "@tanstack/react-router";

import { listTeamReviewsOptions } from "@/api/@tanstack/react-query.gen";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { TeamThreadList } from "@/components/team-place/TeamThreadList";
import { pageHead } from "@/lib/page-title";

import {
	isNotFound,
	isUuid,
	sealedThreads,
	TEAM_REVIEW_PAGE_SIZE,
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
	const reviews = useQuery({
		...listTeamReviewsOptions({
			path: { workspaceSlug, teamProjectId },
			query: { size: TEAM_REVIEW_PAGE_SIZE },
		}),
		enabled: valid && gate.status === "on",
	});

	if (!valid || gate.status === "off" || (reviews.isError && isNotFound(reviews.error))) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}
	const state = panelState(reviews, (page) => ({
		status: "ready" as const,
		threads: sealedThreads(page.content),
	}));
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
					state={state.status === "loading" ? { status: "loading", rows: 3 } : state}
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
