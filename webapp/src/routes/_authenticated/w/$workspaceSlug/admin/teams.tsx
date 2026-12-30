import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { z } from "zod";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	getAllTeamsOptions,
	getAllTeamsQueryKey,
	updateTeamVisibilityMutation,
} from "@/api/@tanstack/react-query.gen";
import type { TeamInfo } from "@/api/types.gen";
import { TeamSetupPage } from "@/areas/workspaces/admin/teams/TeamSetupPage";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess, workspaceAdminState } from "@/hooks/use-workspace-access";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/teams")({
	head: workspaceAdminHead(PAGE_LABELS["team-setup"]),
	validateSearch: z.object({
		q: z.string().max(200).optional().catch(undefined),
	}),
	component: AdminTeamsContainer,
});

function AdminTeamsContainer() {
	const queryClient = useQueryClient();
	const search = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const access = useWorkspaceAccess();
	const { adminWorkspaceSlug: workspaceSlug } = access;
	const slug = workspaceSlug ?? "";
	const hasWorkspace = hasText(workspaceSlug);

	const teamsOptions = getAllTeamsOptions({ path: { workspaceSlug: slug } });
	const teamsQuery = useQuery({ ...teamsOptions, enabled: hasWorkspace });
	useQueryReadRefusal(teamsOptions.queryKey, teamsQuery.isError, teamsQuery.error);

	const teamVisibilityKey = ["team-setup", slug, "team-visibility"] as const;
	const pendingTeams = usePendingMutationIds(teamVisibilityKey, teamVisibilityId);

	const isWriting = (teamId: number) =>
		queryClient.isMutating({
			mutationKey: teamVisibilityKey,
			predicate: (mutation) => teamVisibilityId(mutation.state.variables) === teamId,
		}) > 0;

	const applyTeamChange = async (
		submitted: string,
		teamId: number,
		patch: (team: TeamInfo) => TeamInfo,
	) => {
		const queryKey = getAllTeamsQueryKey({ path: { workspaceSlug: submitted } });
		await queryClient.cancelQueries({ queryKey });
		queryClient.setQueryData<TeamInfo[]>(queryKey, (teams) =>
			teams?.map((team) => (team.id === teamId ? patch(team) : team)),
		);
	};
	const refreshTeams = (
		_data: unknown,
		_error: unknown,
		{ path }: { path: { workspaceSlug: string } },
	) => {
		void queryClient.invalidateQueries({
			queryKey: getAllTeamsQueryKey({ path: { workspaceSlug: path.workspaceSlug } }),
		});
	};

	const updateTeamVisibility = useMutation({
		...filedUnder(teamVisibilityKey, updateTeamVisibilityMutation()),
		onSuccess: async (_data, { path, body }) =>
			applyTeamChange(path.workspaceSlug, path.id, (team) => ({ ...team, hidden: body.hidden })),
		onError: (error, variables) => {
			toast.error("We could not update team visibility", {
				description: `${problemDetailOf(error)} ${inWorkspace(variables.path.workspaceSlug)}`,
			});
		},
		onSettled: refreshTeams,
	});

	const handleHideTeam = async (teamId: number, hidden: boolean) => {
		if (!hasWorkspace || isWriting(teamId)) {
			return;
		}
		try {
			await updateTeamVisibility.mutateAsync({
				path: { workspaceSlug: slug, id: teamId },
				body: { hidden },
			});
		} catch {
			// onError has reported the failure for the submitted workspace.
		}
	};

	if (!hasWorkspace && !access.isLoading && access.error === undefined) {
		return <NoWorkspaceContainer />;
	}

	const teams = retainedRead(teamsQuery);
	return (
		<TeamSetupPage
			teams={teams.data ?? []}
			state={workspaceAdminState(access, teams.state)}
			search={search.q ?? ""}
			onSearchChange={(q) => {
				void navigate({ search: { q: q || undefined }, replace: true, resetScroll: false });
			}}
			pending={{
				teamVisibility: (teamId) => pendingTeams.has(teamId),
			}}
			onHideTeam={handleHideTeam}
		/>
	);
}

function inWorkspace(workspaceSlug: string): string {
	return `In workspace ${workspaceSlug}.`;
}

function teamVisibilityId(variables: unknown) {
	return pathNumber(variables, "id");
}
