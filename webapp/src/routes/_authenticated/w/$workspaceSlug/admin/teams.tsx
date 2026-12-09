import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { z } from "zod";
import { failedReadInFlight } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import type { TeamInfo } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	addLabelToTeamMutation,
	getAllTeamsOptions,
	getAllTeamsQueryKey,
	removeLabelFromTeamMutation,
	updateRepositoryVisibilityMutation,
	updateTeamVisibilityMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { WorkspaceTeamsTable } from "@/components/admin/teams/WorkspaceTeamsTable";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/teams")({
	head: workspaceAdminHead("Team setup"),
	validateSearch: z.object({
		q: z.string().max(200).optional().catch(undefined),
	}),
	component: AdminTeamsContainer,
});

function AdminTeamsContainer() {
	const queryClient = useQueryClient();
	const search = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const {
		adminWorkspaceSlug: workspaceSlug,
		isLoading: isWorkspaceLoading,
		error: workspaceError,
		retryPending: workspaceRetryPending,
		refetch: refetchWorkspace,
	} = useWorkspaceAccess();
	const slug = workspaceSlug ?? "";
	const hasWorkspace = Boolean(workspaceSlug);

	const teamsOptions = getAllTeamsOptions({ path: { workspaceSlug: slug } });
	const teamsQuery = useQuery({ ...teamsOptions, enabled: hasWorkspace });
	useQueryReadRefusal(teamsOptions.queryKey, teamsQuery.isError, teamsQuery.error);

	const teamVisibilityKey = ["team-setup", slug, "team-visibility"] as const;
	const repositoryVisibilityKey = ["team-setup", slug, "repository-visibility"] as const;
	const labelKey = ["team-setup", slug, "label"] as const;
	const pendingTeams = usePendingMutationIds(teamVisibilityKey, teamVisibilityId);
	const pendingRepositories = usePendingMutationIds(
		repositoryVisibilityKey,
		repositoryVisibilityId,
	);
	const pendingLabels = usePendingMutationIds(labelKey, labelChangeId);

	const isWriting = <Id extends number | string>(
		mutationKey: readonly string[],
		id: Id,
		idOf: (variables: unknown) => Id | undefined,
	) =>
		queryClient.isMutating({
			mutationKey,
			predicate: (mutation) => idOf(mutation.state.variables) === id,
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

	const labelWrite = {
		onSuccess: async (
			updated: TeamInfo,
			{ path }: { path: { workspaceSlug: string; teamId: number; labelId: number } },
		) => {
			const savedLabel = updated.labels.find((label) => label.id === path.labelId);
			return applyTeamChange(path.workspaceSlug, path.teamId, (team) => {
				const otherLabels = team.labels.filter((label) => label.id !== path.labelId);
				return { ...team, labels: savedLabel ? [...otherLabels, savedLabel] : otherLabels };
			});
		},
		onError: (error: unknown, { path }: { path: { workspaceSlug: string } }) => {
			toast.error("We could not update the team’s labels", {
				description: `${problemDetailOf(error)} ${inWorkspace(path.workspaceSlug)}`,
			});
		},
		onSettled: refreshTeams,
	};
	const addLabelToTeam = useMutation({
		...filedUnder(labelKey, addLabelToTeamMutation()),
		...labelWrite,
	});
	const removeLabelFromTeam = useMutation({
		...filedUnder(labelKey, removeLabelFromTeamMutation()),
		...labelWrite,
	});

	const updateRepositoryVisibility = useMutation({
		...filedUnder(repositoryVisibilityKey, updateRepositoryVisibilityMutation()),
		onSuccess: async (_data, { path, body }) =>
			applyTeamChange(path.workspaceSlug, path.teamId, (team) => ({
				...team,
				repositories: team.repositories.map((repo) =>
					repo.id === path.repositoryId ? { ...repo, hiddenFromContributions: body.hidden } : repo,
				),
			})),
		onError: (error, variables) => {
			toast.error("We could not update repository visibility", {
				description: `${problemDetailOf(error)} ${inWorkspace(variables.path.workspaceSlug)}`,
			});
		},
		onSettled: refreshTeams,
	});

	const handleHideTeam = async (teamId: number, hidden: boolean) => {
		if (!hasWorkspace || isWriting(teamVisibilityKey, teamId, teamVisibilityId)) {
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

	const handleAddLabelToTeam = async (teamId: number, labelId: number) => {
		if (!hasWorkspace || isWriting(labelKey, `${teamId}:${labelId}`, labelChangeId)) {
			return;
		}
		try {
			await addLabelToTeam.mutateAsync({
				path: { workspaceSlug: slug, teamId, labelId },
			});
		} catch {
			// onError has reported the failure for the submitted workspace.
		}
	};

	const handleRemoveLabelFromTeam = async (teamId: number, labelId: number) => {
		if (!hasWorkspace || isWriting(labelKey, `${teamId}:${labelId}`, labelChangeId)) {
			return;
		}
		try {
			await removeLabelFromTeam.mutateAsync({
				path: { workspaceSlug: slug, teamId, labelId },
			});
		} catch {
			// onError has reported the failure for the submitted workspace.
		}
	};

	const handleToggleRepositoryVisibility = async (
		teamId: number,
		repositoryId: number,
		hidden: boolean,
	) => {
		if (
			!hasWorkspace ||
			isWriting(repositoryVisibilityKey, `${teamId}:${repositoryId}`, repositoryVisibilityId)
		) {
			return;
		}
		try {
			await updateRepositoryVisibility.mutateAsync({
				path: { workspaceSlug: slug, teamId, repositoryId },
				body: { hidden },
			});
		} catch {
			// onError has reported the failure for the submitted workspace.
		}
	};

	if (!hasWorkspace && !isWorkspaceLoading && workspaceError === undefined) {
		return <NoWorkspaceContainer />;
	}

	// The Retry belongs to the error it shows: workspace access first, then the teams list.
	const teamsRetryPending = workspaceRetryPending || failedReadInFlight(teamsQuery);
	const retry = () => {
		if (teamsRetryPending) {
			return;
		}
		// Only what failed reads again: a healthy workspace read that failed now would take the error
		// over from the teams read still running, and re-enable Retry before it settles.
		if (workspaceError !== undefined) {
			refetchWorkspace();
		}
		if (hasWorkspace && teamsQuery.isError) {
			void teamsQuery.refetch({ cancelRefetch: false });
		}
	};
	// A refresh that failed and may pass on retry keeps the teams; anything else is the read's error.
	const refreshFailed =
		teamsQuery.isError && teamsQuery.data !== undefined && queryErrorIsRetryable(teamsQuery.error);

	return (
		<WorkspaceTeamsTable
			teams={teamsQuery.data ?? []}
			loading={isWorkspaceLoading || teamsQuery.isLoading || !hasText(workspaceSlug)}
			error={workspaceError ?? (refreshFailed ? undefined : teamsQuery.error)}
			retryPending={teamsRetryPending}
			refreshFailure={
				refreshFailed
					? { error: teamsQuery.error, pending: teamsRetryPending, onRetry: retry }
					: undefined
			}
			search={search.q ?? ""}
			onSearchChange={(q) => {
				void navigate({ search: { q: q || undefined }, replace: true, resetScroll: false });
			}}
			onRetry={retry}
			pending={{
				teamVisibility: (teamId) => pendingTeams.has(teamId),
				repositoryVisibility: (teamId, repositoryId) =>
					pendingRepositories.has(`${teamId}:${repositoryId}`),
				label: (teamId, labelId) => pendingLabels.has(`${teamId}:${labelId}`),
			}}
			onHideTeam={handleHideTeam}
			onToggleRepositoryVisibility={handleToggleRepositoryVisibility}
			onAddLabelToTeam={handleAddLabelToTeam}
			onRemoveLabelFromTeam={handleRemoveLabelFromTeam}
		/>
	);
}

function inWorkspace(workspaceSlug: string): string {
	return `In workspace ${workspaceSlug}.`;
}

function teamVisibilityId(variables: unknown) {
	return pathNumber(variables, "id");
}

function teamEntryId(variables: unknown, field: "repositoryId" | "labelId") {
	const teamId = pathNumber(variables, "teamId");
	const entryId = pathNumber(variables, field);
	return teamId === undefined || entryId === undefined ? undefined : `${teamId}:${entryId}`;
}

function repositoryVisibilityId(variables: unknown) {
	return teamEntryId(variables, "repositoryId");
}

function labelChangeId(variables: unknown) {
	return teamEntryId(variables, "labelId");
}
