import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, useMatchRoute, useNavigate } from "@tanstack/react-router";

import {
	getTeamProjectOptions,
	leaveTeamProjectMutation,
	requestTeamReviewMutation,
} from "@/api/@tanstack/react-query.gen";
import { RequestVersionReview } from "@/areas/workspaces/team-place/RequestVersionReview";
import {
	type SubmittedVersionData,
	SubmittedVersions,
	listedVersionTitle,
} from "@/areas/workspaces/team-place/SubmittedVersions";
import { WithdrawTeamVersion } from "@/areas/workspaces/team-place/WithdrawTeamVersion";
import { LeaveTeamProject } from "@/areas/workspaces/team-projects/LeaveTeamProject";
import { TeamProjectPage } from "@/areas/workspaces/team-projects/TeamProjectPage";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { StandardPageSurface } from "@/components/layout/StandardPageSurface";
import { pageHead } from "@/lib/page-title";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import {
	invalidateWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";

import { isNotFound, isUuid } from "./reviews/-team-review-reads";
import { useWithdrawListedVersion } from "./reviews/-withdraw-version";
import { useSubmittedVersions } from "./versions/-team-version-reads";

/** Every read that a person loses with their place in a team. */
const TEAM_READS: ReadonlySet<string> = new Set([
	"listMyTeamProjects",
	"listTeamProjects",
	"getTeamProject",
	"listTeamVersions",
	"getTeamVersion",
	"listTeamReviews",
	"getTeamReview",
	"getTeamReviewFileCoverage",
	"listTeamReviewResults",
	"compareTeamReview",
	"getTeamDiscussion",
	"listTeamDecisions",
]);

/** Where a version's review shows up. */
const REVIEW_LISTS: ReadonlySet<string> = new Set(["listTeamReviews"]);

/** The page of one team project. Only a current member opens it: everyone else gets the not-found page. */
export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/",
)({
	head: pageHead("Team project"),
	component: TeamProjectRoute,
});

/** No answer, or a server failure, can come after the server took the person out, so it does not say that they stay. */
function leaveErrorOf(error: unknown): string {
	const status = problemStatusOf(error);
	return status === undefined || status >= 500
		? "We could not confirm that you left the team. Try again."
		: problemDetailOf(error);
}

function TeamProjectRoute() {
	const params = Route.useParams();
	const { workspaceSlug, teamProjectId } = params;
	const queryClient = useQueryClient();
	const matchRoute = useMatchRoute();
	const navigate = useNavigate();
	const valid = isUuid(teamProjectId);
	const team = useQuery({
		...getTeamProjectOptions({ path: { workspaceSlug, teamId: teamProjectId } }),
		enabled: valid,
	});
	const { state: versions, reviewsFailure } = useSubmittedVersions(
		workspaceSlug,
		teamProjectId,
		valid,
	);

	const left = async () => {
		toast.success(
			team.data === undefined ? "You left the team" : `You left Team ${team.data.name}`,
		);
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
				to: "/w/$workspaceSlug/teams",
				params: { workspaceSlug },
				replace: true,
			});
		}
		await resetWorkspaceReads(queryClient, workspaceSlug, TEAM_READS);
	};
	const leave = useMutation({
		...leaveTeamProjectMutation(),
		onSuccess: left,
		// The person left and only the recovery record waits.
		onError: async (error) => (isProblemType(error, "journal-pending") ? left() : undefined),
	});

	if (
		!valid ||
		isNotFound(team.error) ||
		(versions.status === "error" && isNotFound(versions.error))
	) {
		return <PageError cause="not-found" />;
	}
	return (
		<StandardPageSurface>
			<TeamProjectPage
				state={panelState(team, (data) => ({ status: "ready" as const, team: data }))}
				reviewsLink={
					<Link to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews" params={params} />
				}
				versions={
					<SubmittedVersions
						state={versions}
						reviewsFailure={reviewsFailure}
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
							<RequestListedVersionReview {...params} version={version} headingId={headingId} />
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
							pending={leave.isPending}
							error={leave.isError ? leaveErrorOf(leave.error) : undefined}
							onLeave={() => leave.mutate({ path: { workspaceSlug, teamId: teamProjectId } })}
						/>
					)
				}
			/>
		</StandardPageSurface>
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
}: ListedVersionProps) {
	const queryClient = useQueryClient();
	const request = useMutation({
		...requestTeamReviewMutation(),
		onSuccess: async () => invalidateWorkspaceReads(queryClient, workspaceSlug, REVIEW_LISTS),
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
