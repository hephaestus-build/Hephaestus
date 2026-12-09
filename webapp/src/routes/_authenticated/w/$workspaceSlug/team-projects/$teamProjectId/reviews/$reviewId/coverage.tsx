import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useRouter } from "@tanstack/react-router";

import {
	getTeamReviewFileCoverageOptions,
	getTeamReviewOptions,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import {
	type FileCoverageState,
	FileCoverageTree,
} from "@/components/review-coverage/FileCoverageTree";
import { pageHead } from "@/lib/page-title";

import {
	isNotFound,
	isUuid,
	teamThread,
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
	const enabled = valid && gate.status === "on";
	const detail = useQuery({
		...getTeamReviewOptions({ path: { workspaceSlug, reviewId } }),
		enabled,
	});
	const namesReview =
		detail.data !== undefined &&
		detail.data.audience.teamProjectId === teamProjectId.toLowerCase() &&
		teamThread(detail.data) !== undefined;
	const canReadCoverage = enabled && detail.isSuccess && namesReview;
	const coverage = useQuery({
		...getTeamReviewFileCoverageOptions({ path: params }),
		enabled: canReadCoverage,
	});

	const refused =
		(detail.isError && isNotFound(detail.error)) ||
		(canReadCoverage && coverage.isError && isNotFound(coverage.error));
	if (!valid || gate.status === "off" || refused || (detail.isSuccess && !namesReview)) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}
	if (enabled && detail.isError) {
		return (
			<PageError
				cause="failed"
				onRetry={() => {
					void detail.refetch();
				}}
			/>
		);
	}

	const state: FileCoverageState = canReadCoverage
		? panelState(coverage, (data): FileCoverageState => ({
				status: "ready",
				coverage: {
					...data,
					contentState: data.contentState === "SHOWN" ? "SHOWN" : "UNAVAILABLE",
				},
			}))
		: { status: "loading" };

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
					state={state}
					itemHeading="The reviewed version"
					observationHref={(resultId) =>
						router.buildLocation({ to: REVIEW, params, hash: `observation-${resultId}` }).href
					}
				/>
			</PageLayout>
		</StandardPageSurface>
	);
}
