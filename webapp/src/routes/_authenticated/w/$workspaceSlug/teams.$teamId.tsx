import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";

import {
	addLabelToTeamMutation,
	getActivityFacetsOptions,
	getActivityWorkOptions,
	getAllTeamsOptions,
	getWorkspaceTeamOptions,
	removeLabelFromTeamMutation,
	updateRepositoryVisibilityMutation,
	updateTeamVisibilityMutation,
} from "@/api/@tanstack/react-query.gen";
import { ActivityWorkLog } from "@/areas/work/activity/ActivityWorkLog";
import { WorkspaceTeamPage } from "@/areas/workspaces/people/WorkspaceTeamPage";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/teams/$teamId")({
	head: pageHead("Team"),
	beforeLoad: ({ params }) => {
		const teamId = Number(params.teamId);
		if (!Number.isSafeInteger(teamId) || teamId <= 0) {
			throw notFound();
		}
		return { teamId };
	},
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	component: Team,
});

function Team() {
	const { workspaceSlug } = Route.useParams();
	const { teamId } = Route.useRouteContext();
	const path = { workspaceSlug, teamId };
	const options = getWorkspaceTeamOptions({ path });
	const team = useQuery(options);
	const teams = useQuery(getAllTeamsOptions({ path: { workspaceSlug } }));
	useQueryReadRefusal(options.queryKey, team.isError, team.error);
	const access = useWorkspaceAccess();
	const facetsOptions = getActivityFacetsOptions({ path: { workspaceSlug } });
	const facets = useQuery({
		...facetsOptions,
		enabled: access.isAdmin && access.role !== undefined,
	});
	useQueryReadRefusal(facetsOptions.queryKey, facets.isError, facets.error);
	const workOptions = getActivityWorkOptions({
		path: { workspaceSlug },
		query: { team: String(teamId), range: "30d", size: 4 },
	});
	const showRecentWork = team.data?.hidden === false && access.role !== undefined;
	const recentWork = useQuery({ ...workOptions, enabled: showRecentWork });
	useQueryReadRefusal(workOptions.queryKey, recentWork.isError, recentWork.error);
	const client = useQueryClient();
	const onSuccess = async () => {
		await invalidateWorkspaceReads(
			client,
			workspaceSlug,
			new Set([
				...MEMBER_VISIBILITY_READS,
				"getActivityFacets",
				"getWorkspaceTeam",
				"getWorkspacePerson",
				"listWorkspacePeople",
			]),
		);
	};
	const teamChange = useMutation({
		...updateTeamVisibilityMutation(),
		onSuccess,
		onError: reportTeamError,
	});
	const repoChange = useMutation({
		...updateRepositoryVisibilityMutation(),
		onSuccess,
		onError: reportTeamError,
	});
	const labelAdd = useMutation({
		...addLabelToTeamMutation(),
		onSuccess,
		onError: reportTeamError,
	});
	const labelRemove = useMutation({
		...removeLabelFromTeamMutation(),
		onSuccess,
		onError: reportTeamError,
	});
	const savedLabel = labelAdd.isPending ? labelAdd.variables : labelRemove.variables;

	return (
		<WorkspaceTeamPage
			workspaceSlug={workspaceSlug}
			activityRepositories={
				facets.isSuccess ? new Set(facets.data.repositories.map(({ id }) => id)) : undefined
			}
			state={panelState(team, (visible) => ({
				status: "ready" as const,
				team: visible,
				subteams: teams.isError
					? []
					: (teams.data?.filter((item) => item.parentId === teamId) ?? []),
			}))}
			recentWork={
				showRecentWork ? (
					<ActivityWorkLog
						state={panelState(recentWork, ({ content }) => ({
							status: "ready" as const,
							items: content,
							stale: false,
							hasMore: false,
							isLoadingMore: false,
							onLoadMore: () => undefined,
						}))}
						subject={{ people: "several" }}
						personLink={(person) => (
							<Link
								to="/w/$workspaceSlug/people/$personId"
								params={{ workspaceSlug, personId: `scm-${person.id}` }}
							/>
						)}
						providerType={toScmProviderType(access.chromeWorkspace?.providerType)}
					/>
				) : undefined
			}
			settings={
				access.isAdmin
					? {
							changeTeam: (hidden) =>
								teamChange.mutate({ path: { workspaceSlug, id: teamId }, body: { hidden } }),
							changeRepository: (repositoryId, hidden) =>
								repoChange.mutate({ path: { ...path, repositoryId }, body: { hidden } }),
							addLabel: async (_id, labelId) => {
								await labelAdd.mutateAsync({ path: { ...path, labelId } });
							},
							removeLabel: async (_id, labelId) => {
								await labelRemove.mutateAsync({ path: { ...path, labelId } });
							},
							savingTeam: teamChange.isPending,
							savingRepository: repoChange.isPending
								? repoChange.variables.path.repositoryId
								: undefined,
							savingLabel:
								labelAdd.isPending || labelRemove.isPending ? savedLabel?.path.labelId : undefined,
						}
					: undefined
			}
		/>
	);
}

function reportTeamError(error: unknown) {
	toast.error("We could not save the team settings", { description: problemDetailOf(error) });
}
