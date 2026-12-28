import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { lazy, Suspense } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

import {
	listMemberWorkOptions,
	addLabelToTeamMutation,
	getActivityFacetsOptions,
	getAllTeamsOptions,
	getWorkspaceTeamOptions,
	removeLabelFromTeamMutation,
	updateRepositoryVisibilityMutation,
	updateTeamVisibilityMutation,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceTeamPage } from "@/areas/workspaces/people/WorkspaceTeamPage";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasScmActivity } from "@/lib/provider/provider-terms";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const TeamActivity = lazy(async () => {
	const { TeamActivity: Component } = await import("./-TeamActivity");
	return { default: Component };
});

export function TeamView({
	workspaceSlug,
	teamId,
	manage = false,
}: {
	workspaceSlug: string;
	teamId: number;
	manage?: boolean;
}) {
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
	const providerType = access.chromeWorkspace?.providerType;
	const showRecentWork =
		!manage && !team.isError && team.data?.hidden === false && access.role !== undefined;
	const openOptions = listMemberWorkOptions({ path: { workspaceSlug } });
	const open = useQuery({
		...openOptions,
		enabled: showRecentWork && hasScmActivity(providerType),
	});
	useQueryReadRefusal(openOptions.queryKey, open.isError, open.error);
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
			manage={manage}
			manageButton={
				!manage && access.isAdmin ? (
					<ManageButton
						render={
							<Link
								to="/w/$workspaceSlug/teams/$teamId/manage"
								search
								params={{ workspaceSlug, teamId: String(teamId) }}
							/>
						}
					/>
				) : undefined
			}
			workspaceSlug={workspaceSlug}
			teams={teams.data}
			memberWork={open.isError || !showRecentWork ? undefined : open.data}
			memberWorkError={
				open.isError && (
					<QueryErrorAlert
						title="Couldn’t load open work"
						error={open.error}
						pending={open.isFetching}
						onRetry={() => {
							void open.refetch();
						}}
					/>
				)
			}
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
			activity={
				showRecentWork && hasScmActivity(providerType) ? (
					<Suspense fallback={<p role="status">Loading team work…</p>}>
						<TeamActivity
							workspaceSlug={workspaceSlug}
							teamId={teamId}
							providerType={providerType}
							reviewSubjects={
								access.hasAdminMembership && team.data && open.isSuccess
									? { members: team.data.members, work: open.data }
									: undefined
							}
						/>
					</Suspense>
				) : undefined
			}
			settings={
				manage && access.isAdmin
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
