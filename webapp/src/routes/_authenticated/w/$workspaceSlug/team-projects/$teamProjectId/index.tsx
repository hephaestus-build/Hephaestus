import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, useMatchRoute, useNavigate } from "@tanstack/react-router";

import { getTeamProjectOptions, requestTeamReviewMutation } from "@/api/@tanstack/react-query.gen";
import { useLeaveTeamProject } from "@/areas/workspaces/hooks/use-leave-team-project";
import { RequestVersionReview } from "@/areas/workspaces/team-place/RequestVersionReview";
import {
	type SubmittedVersionData,
	SubmittedVersions,
	listedVersionTitle,
} from "@/areas/workspaces/team-place/SubmittedVersions";
import { WithdrawTeamVersion } from "@/areas/workspaces/team-place/WithdrawTeamVersion";
import { LeaveTeamProject } from "@/areas/workspaces/team-projects/LeaveTeamProject";
import { TeamProjectPage } from "@/areas/workspaces/team-projects/TeamProjectPage";
import { PageError } from "@/components/patterns/status/PageError";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

import { isAccessLost, isUuid } from "./reviews/-team-review-reads";
import { useWithdrawListedVersion } from "./reviews/-withdraw-version";
import { useSubmittedVersions } from "./versions/-team-version-reads";

/** Where a version's review shows up. */
const REVIEW_LISTS: ReadonlySet<string> = new Set(["listTeamReviews"]);

/** The page of one team project. Only a current member opens it: everyone else gets the not-found page. */
export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/",
)({
	head: pageHead("Team project"),
	component: TeamProjectRoute,
});

function TeamProjectRoute() {
	const params = Route.useParams();
	const { workspaceSlug, teamProjectId } = params;
	const matchRoute = useMatchRoute();
	const navigate = useNavigate();
	const valid = isUuid(teamProjectId);
	const team = useQuery({
		...getTeamProjectOptions({ path: { workspaceSlug, teamId: teamProjectId } }),
		enabled: valid,
	});
	const {
		state: versions,
		reviewsFailure,
		stale,
		accessLost,
		onRequested,
	} = useSubmittedVersions(workspaceSlug, teamProjectId, valid);

	const leaveTeamPages = async () => {
		// The person may have opened another page since. First off the team's pages, so that none of them reads again
		// and shows the refusal.
		if (
			matchRoute({
				to: "/w/$workspaceSlug/team-projects/$teamProjectId",
				params,
				fuzzy: true,
			}) !== false
		) {
			await navigate({
				to: "/w/$workspaceSlug/people",
				params: { workspaceSlug },
				replace: true,
			});
		}
	};
	const leave = useLeaveTeamProject(
		workspaceSlug,
		{ id: teamProjectId, name: team.data?.name },
		leaveTeamPages,
	);

	if (!valid || isAccessLost(team.error) || accessLost) {
		return <PageError cause="not-found" />;
	}
	return (
		<TeamProjectPage
			state={panelState(team, (data) => ({ status: "ready" as const, team: data }))}
			teamsLink={<Link to="/w/$workspaceSlug/people" params={{ workspaceSlug }} />}
			reviewsLink={
				<Link to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews" params={params} />
			}
			versions={
				<SubmittedVersions
					state={versions}
					reviewsFailure={reviewsFailure}
					stale={stale}
					versionLink={(versionId) => (
						<Link
							to="/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId"
							params={{ ...params, versionId }}
						/>
					)}
					reviewLink={(reviewId) => (
						<Link
							to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
							params={{ ...params, reviewId }}
						/>
					)}
					requestReview={(version, headingId) => (
						<RequestListedVersionReview
							{...params}
							version={version}
							headingId={headingId}
							onRequested={onRequested}
						/>
					)}
					withdraw={(version, headingId) => (
						<WithdrawListedVersion {...params} version={version} headingId={headingId} />
					)}
				/>
			}
			leave={
				team.data !== undefined && (
					<LeaveTeamProject
						teamName={team.data.name}
						pending={leave.pending}
						error={leave.error}
						onLeave={leave.send}
					/>
				)
			}
		/>
	);
}

interface ListedVersionProps {
	workspaceSlug: string;
	teamProjectId: string;
	version: SubmittedVersionData;
	headingId: string;
}

/** The team's current review setup applies: a member does not choose one. */
function RequestListedVersionReview({
	workspaceSlug,
	teamProjectId,
	version,
	headingId,
	onRequested,
}: ListedVersionProps & { onRequested: (versionId: string) => void }) {
	const queryClient = useQueryClient();
	const request = useMutation({
		...requestTeamReviewMutation(),
		onSuccess: async (_requested, { body }) => {
			onRequested(body.versionId);
			await invalidateWorkspaceReads(queryClient, workspaceSlug, REVIEW_LISTS);
		},
	});
	return (
		<RequestVersionReview
			versionTitle={listedVersionTitle(version)}
			pending={request.isPending}
			error={request.isError ? problemDetailOf(request.error) : undefined}
			onRequest={() =>
				request.mutate({
					path: { workspaceSlug, teamProjectId },
					body: { versionId: version.versionId },
				})
			}
			headingId={headingId}
		/>
	);
}

function WithdrawListedVersion({
	workspaceSlug,
	teamProjectId,
	version,
	headingId,
}: ListedVersionProps) {
	const { send, pending, error } = useWithdrawListedVersion(
		workspaceSlug,
		teamProjectId,
		version.versionId,
	);
	return (
		<WithdrawTeamVersion
			versionNumber={version.number}
			versionTitle={listedVersionTitle(version)}
			pending={pending}
			error={error}
			onWithdraw={send}
			headingId={headingId}
		/>
	);
}
