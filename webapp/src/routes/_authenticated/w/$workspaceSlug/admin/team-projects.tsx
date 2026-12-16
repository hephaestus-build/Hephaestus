import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";

import {
	addTeamProjectMemberMutation,
	createTeamProjectMutation,
	getWorkspaceOptions,
	listMembershipsOptions,
	listTeamProjectsOptions,
	listTeamProjectsQueryKey,
	removeTeamProjectMemberMutation,
	removeTeamProjectMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceMembership } from "@/api/types.gen";
import {
	RemoveTeamMemberDialog,
	type TeamMemberRemoval,
} from "@/components/admin/team-projects/RemoveTeamMemberDialog";
import { RemoveTeamProjectDialog } from "@/components/admin/team-projects/RemoveTeamProjectDialog";
import type {
	TeamProjectPerson,
	TeamProjectRow,
} from "@/components/admin/team-projects/team-projects";
import {
	TeamProjectsPage,
	type TeamProjectsState,
} from "@/components/admin/team-projects/TeamProjectsPage";
import { pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useUpdateWorkspaceFeatures } from "@/hooks/use-update-workspace-features";
import { workspaceAdminHead } from "@/lib/page-title";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/team-projects")({
	head: workspaceAdminHead("Team projects"),
	component: TeamProjectsRoute,
});

/** The server's largest page. Both lists are read whole, because a team can add any current member. */
const PAGE_SIZE = 100;

function laterPages(totalPages: number | undefined): number[] {
	return Array.from({ length: Math.max(0, (totalPages ?? 1) - 1) }, (_, index) => index + 1);
}

const teamIdOf = (variables: unknown) => pathString(variables, "teamId");

/** Each team change is filed under this key, so the page knows which teams have a change in flight. */
const TEAM_CHANGE = ["team-project-change"] as const;

function personOf(membership: WorkspaceMembership): TeamProjectPerson {
	const { account } = membership;
	const login = account.identities.find((identity) => hasText(identity.login))?.login;
	return {
		accountId: Number(account.id),
		displayName: hasText(account.displayName) ? account.displayName : (login ?? account.id),
		login,
		avatarUrl: account.avatarUrl,
	};
}

function TeamProjectsRoute() {
	const { workspaceSlug } = Route.useParams();
	const queryClient = useQueryClient();

	const workspace = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const mentorOn = workspace.data?.teamMentorEnabled === true;

	const teamsRead = (page: number) =>
		listTeamProjectsOptions({ path: { workspaceSlug }, query: { page, size: PAGE_SIZE } });
	const membersRead = (page: number) =>
		listMembershipsOptions({ path: { workspaceSlug }, query: { page, size: PAGE_SIZE } });
	const firstTeams = useQuery({ ...teamsRead(0), enabled: mentorOn });
	const firstMembers = useQuery({ ...membersRead(0), enabled: mentorOn });
	const moreTeams = useQueries({
		queries: laterPages(firstTeams.data?.totalPages).map((page) => ({
			...teamsRead(page),
			enabled: mentorOn,
		})),
	});
	const moreMembers = useQueries({
		queries: laterPages(firstMembers.data?.totalPages).map((page) => ({
			...membersRead(page),
			enabled: mentorOn,
		})),
	});
	const teamPages = [firstTeams, ...moreTeams];
	const memberPages = [firstMembers, ...moreMembers];
	const reads = [workspace, ...teamPages, ...memberPages];

	const rereadTeams = async () =>
		queryClient.invalidateQueries({
			queryKey: listTeamProjectsQueryKey({ path: { workspaceSlug } }),
		});

	const [failedTeamIds, setFailedTeamIds] = useState<ReadonlySet<string>>(new Set());
	const [memberRemoval, setMemberRemoval] = useState<TeamMemberRemoval | null>(null);
	const [teamRemoval, setTeamRemoval] = useState<TeamProjectRow | null>(null);

	const updateFeatures = useUpdateWorkspaceFeatures(workspaceSlug, {
		success: "Team mentor setting saved.",
		error: "The team mentor setting was not saved.",
	});
	const create = useMutation({
		...createTeamProjectMutation(),
		onError: (error) =>
			toast.error("The team project was not created.", { description: problemDetailOf(error) }),
		onSettled: rereadTeams,
	});
	const teamChange = (failure: string) => ({
		mutationKey: TEAM_CHANGE,
		// A team's next change clears only that team's failure.
		onMutate: (variables: { path: { teamId: string } }) =>
			setFailedTeamIds(
				(failed) => new Set([...failed].filter((id) => id !== variables.path.teamId)),
			),
		onError: (error: unknown, variables: { path: { teamId: string } }) => {
			// The change is made and only its recovery record waits, so the team shows it as done.
			if (isProblemType(error, "journal-pending")) {
				return;
			}
			setFailedTeamIds((failed) => new Set(failed).add(variables.path.teamId));
			toast.error(failure, { description: problemDetailOf(error) });
		},
		onSettled: rereadTeams,
	});
	const addMember = useMutation({
		...addTeamProjectMemberMutation(),
		...teamChange("The member was not added."),
	});
	const removeMember = useMutation({
		...removeTeamProjectMemberMutation(),
		...teamChange("The member was not removed."),
	});
	const removeTeam = useMutation({
		...removeTeamProjectMutation(),
		...teamChange("The team project was not removed."),
	});

	const pendingTeamIds = usePendingMutationIds(TEAM_CHANGE, teamIdOf);

	// A read that is off while the mentor is off cannot fail the page, and Retry reads only the reads that are on.
	const activeReads = mentorOn ? reads : [workspace];
	const failed = activeReads.find((read) => read.isError);
	const retryPending = activeReads.some((read) => read.isError && read.isFetching);

	const state: TeamProjectsState = (() => {
		// "Off" comes before an error: the mentor can be turned off while a team read had failed.
		if (workspace.isError) {
			return {
				status: "error",
				error: workspace.error,
				pending: workspace.isFetching,
				onRetry: () => {
					void workspace.refetch();
				},
			};
		}
		if (workspace.data === undefined) {
			return { status: "loading", rows: 2 };
		}
		if (!mentorOn) {
			return { status: "off" };
		}
		if (failed !== undefined) {
			return {
				status: "error",
				error: failed.error,
				pending: retryPending,
				onRetry: () => {
					for (const read of activeReads) {
						if (read.isError) {
							void read.refetch();
						}
					}
				},
			};
		}
		if ([...teamPages, ...memberPages].some((read) => read.data === undefined)) {
			return { status: "loading", rows: 2 };
		}
		return {
			status: "ready",
			teams: teamPages.flatMap((read) => read.data?.content ?? []),
			workspaceMembers: memberPages
				.flatMap((read) => read.data?.content ?? [])
				// The server answers the add of an account that is not active with 404.
				.filter(
					(membership) => membership.leftAt === null && membership.account.status === "ACTIVE",
				)
				.map(personOf),
		};
	})();

	return (
		<>
			<TeamProjectsPage
				state={state}
				mentor={
					workspace.data === undefined
						? undefined
						: {
								enabled: mentorOn,
								pending: updateFeatures.isPending,
								onChange: (teamMentorEnabled) =>
									updateFeatures.mutate({ path: { workspaceSlug }, body: { teamMentorEnabled } }),
							}
				}
				creating={create.isPending}
				onCreate={(name) =>
					create.mutate({
						path: { workspaceSlug },
						body: { name, requestKey: crypto.randomUUID() },
					})
				}
				onAddMember={(team, accountId) =>
					addMember.mutate({ path: { workspaceSlug, teamId: team.id, accountId } })
				}
				onRemoveMember={(team, member) => setMemberRemoval({ team, member })}
				onRemoveTeam={setTeamRemoval}
				pendingTeamIds={pendingTeamIds}
				failedTeamIds={failedTeamIds}
			/>
			<RemoveTeamMemberDialog
				removal={memberRemoval}
				onConfirm={({ team, member }) =>
					removeMember.mutate({
						path: { workspaceSlug, teamId: team.id, accountId: member.accountId },
					})
				}
				onClose={() => setMemberRemoval(null)}
			/>
			<RemoveTeamProjectDialog
				team={teamRemoval}
				onConfirm={(team) => removeTeam.mutate({ path: { workspaceSlug, teamId: team.id } })}
				onClose={() => setTeamRemoval(null)}
			/>
		</>
	);
}
