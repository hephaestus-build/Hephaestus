import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useRouter } from "@tanstack/react-router";

import { getTeamReviewFileCoverageOptions } from "@/api/@tanstack/react-query.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { FileCoverageTree } from "@/components/review-coverage/FileCoverageTree";
import { pageHead } from "@/lib/page-title";

import {
	isNotFound,
	isUuid,
	useTeamMentorGate,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

const REVIEW = "/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage",
)({
	head: pageHead("What this review covered"),
	component: ProjectReviewCoverageRoute,
});

function ProjectReviewCoverageRoute() {
	const params = Route.useParams();
	const { workspaceSlug, teamProjectId, reviewId } = params;
	const router = useRouter();
	const gate = useTeamMentorGate(workspaceSlug);
	const valid = isUuid(teamProjectId) && isUuid(reviewId);
	// Scoped to the team project: a review of another team answers 404, as an unknown one does.
	const coverage = useQuery({
		...getTeamReviewFileCoverageOptions({ path: params }),
		enabled: valid && gate.status === "on",
	});

	if (!valid || gate.status === "off" || (coverage.isError && isNotFound(coverage.error))) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}
	return (
		<StandardPageSurface>
			<PageLayout>
				<PageHeader
					title="What this review covered"
					description={
						<InlineLink render={<Link to={REVIEW} params={params} />}>
							Back to the review
						</InlineLink>
					}
				/>
				<FileCoverageTree
					state={panelState(coverage, (data) => ({ status: "ready" as const, coverage: data }))}
					observationHref={(resultId) =>
						router.buildLocation({ to: REVIEW, params, hash: `observation-${resultId}` }).href
					}
				/>
			</PageLayout>
		</StandardPageSurface>
	);
}
