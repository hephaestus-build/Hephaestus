import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	addTeamProjectMemberMutation,
	createTeamProjectMutation,
	getWorkspaceOptions,
	listMembershipsOptions,
	listPracticesOptions,
	listTeamProjectsOptions,
	listTeamProjectsQueryKey,
	offerTeamReviewSetupMutation,
	removeTeamProjectMemberMutation,
	removeTeamProjectMutation,
	withdrawTeamReviewSetupMutation,
} from "@/api/@tanstack/react-query.gen";
import type { Practice, WorkspaceMembership } from "@/api/types.gen";
import { OfferReviewSetupDialog } from "@/areas/workspaces/admin/team-projects/OfferReviewSetupDialog";
import {
	RemoveTeamMemberDialog,
	type TeamMemberRemoval,
} from "@/areas/workspaces/admin/team-projects/RemoveTeamMemberDialog";
import { RemoveTeamProjectDialog } from "@/areas/workspaces/admin/team-projects/RemoveTeamProjectDialog";
import type {
	TeamProjectPerson,
	TeamProjectRow,
	TeamReviewPractice,
} from "@/areas/workspaces/admin/team-projects/team-projects";
import {
	TeamProjectsPage,
	type TeamProjectsState,
} from "@/areas/workspaces/admin/team-projects/TeamProjectsPage";
import { WithdrawReviewSetupDialog } from "@/areas/workspaces/admin/team-projects/WithdrawReviewSetupDialog";
import { pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useUpdateWorkspaceFeatures } from "@/hooks/use-update-workspace-features";
import { workspaceAdminHead } from "@/lib/page-title";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

import { TeamJoinLink } from "./-TeamJoinLink";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/team-projects")({
	head: workspaceAdminHead(PAGE_LABELS["team-projects"]),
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

/** The prefix of every kind of work that a team project owns (ADR 0165). The server refuses a practice of another kind. */
const TEAM_WORK_PREFIX = "team.";

/** A practice without a definition has no reviewer to name, so a setup cannot offer it. */
function reviewPractices(all: Practice[]): TeamReviewPractice[] {
	return all.flatMap(({ id, slug, kind, state, currentVersion }) =>
		currentVersion.definition === null
			? []
			: {
					id: Number(id),
					slug,
					name: currentVersion.definition.name,
					kind,
					teamWork: kind.startsWith(TEAM_WORK_PREFIX),
					reviewedBy: currentVersion.definition.reviewedBy.by,
					stopped: state === "STOPPED",
				},
	);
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
	const firstTeams = useQuery(teamsRead(0));
	const firstMembers = useQuery({ ...membersRead(0), enabled: mentorOn });
	const moreTeams = useQueries({
		queries: laterPages(firstTeams.data?.totalPages).map((page) => teamsRead(page)),
	});
	const moreMembers = useQueries({
		queries: laterPages(firstMembers.data?.totalPages).map((page) => ({
			...membersRead(page),
			enabled: mentorOn,
		})),
	});
	const practices = useQuery({
		...listPracticesOptions({ path: { workspaceSlug } }),
		enabled: mentorOn,
		select: reviewPractices,
	});
	const teamPages = [firstTeams, ...moreTeams];
	const memberPages = [firstMembers, ...moreMembers];
	const reads = [workspace, ...teamPages, ...memberPages, practices];

	const rereadTeams = async () =>
		queryClient.invalidateQueries({
			queryKey: listTeamProjectsQueryKey({ path: { workspaceSlug } }),
		});

	const [failedTeamIds, setFailedTeamIds] = useState<ReadonlySet<string>>(new Set());
	const [memberRemoval, setMemberRemoval] = useState<TeamMemberRemoval | null>(null);
	const [teamRemoval, setTeamRemoval] = useState<TeamProjectRow | null>(null);
	const [offering, setOffering] = useState<TeamProjectRow | null>(null);
	const [withdrawing, setWithdrawing] = useState<TeamProjectRow | null>(null);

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
	// `failure` is the toast. A change that reports its refusal elsewhere passes none. `done` runs with the team once its change is made.
	const teamChange = (failure: string | undefined, done?: (teamId: string) => void) => ({
		mutationKey: TEAM_CHANGE,
		// A team's next change clears only that team's failure.
		onMutate: (variables: { path: { teamId: string } }) =>
			setFailedTeamIds(
				(failed) => new Set([...failed].filter((id) => id !== variables.path.teamId)),
			),
		onError: (error: unknown, variables: { path: { teamId: string } }) => {
			// The change is made and only its recovery record waits, so the team shows it as done.
			if (isProblemType(error, "journal-pending")) {
				done?.(variables.path.teamId);
				return;
			}
			setFailedTeamIds((failed) => new Set(failed).add(variables.path.teamId));
			if (failure !== undefined) {
				toast.error(failure, { description: problemDetailOf(error) });
			}
		},
		onSuccess: (_data: unknown, variables: { path: { teamId: string } }) =>
			done?.(variables.path.teamId),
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

	// The dialog shows the server's reason beside the choice, and the team shows that the change was not saved.
	const offer = useMutation({
		...offerTeamReviewSetupMutation(),
		...teamChange(undefined, (teamId) =>
			// A result closes the dialog of the team that offered, not one that opened since.
			setOffering((open) => (open?.id === teamId ? null : open)),
		),
	});
	const withdraw = useMutation({
		...withdrawTeamReviewSetupMutation(),
		...teamChange("The review setup was not withdrawn."),
	});

	const pendingTeamIds = usePendingMutationIds(TEAM_CHANGE, teamIdOf);

	// A read that is off while the mentor is off cannot fail the page, and Retry reads only the reads that are on.
	const activeReads = mentorOn ? reads : [workspace, ...teamPages];
	const failed = activeReads.find((read) => read.isError);
	const retryPending = activeReads.some((read) => read.isError && read.isFetching);

	const state: TeamProjectsState = (() => {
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
		const teams = teamPages.flatMap((read) => read.data?.content ?? []);
		let list: Extract<TeamProjectsState, { status: "off" }>["list"] = { status: "ready", teams };
		if (failed !== undefined) {
			list = {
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
		} else if (activeReads.some((read) => read.data === undefined)) {
			list = { status: "loading", rows: 2 };
		}
		if (!mentorOn) {
			return { status: "off", list };
		}
		if (list.status !== "ready") {
			return list;
		}
		return {
			status: "ready",
			teams,
			workspaceMembers: memberPages
				.flatMap((read) => read.data?.content ?? [])
				// The server answers the add of an account that is not active with 404.
				.filter(
					(membership) => membership.leftAt === null && membership.account.status === "ACTIVE",
				)
				.map(personOf),
			practices: practices.data ?? [],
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
				onOfferSetup={(team) => {
					offer.reset();
					setOffering(team);
				}}
				onWithdrawSetup={setWithdrawing}
				joinLink={(team) => (
					<TeamJoinLink workspaceSlug={workspaceSlug} team={team} mentorOff={!mentorOn} />
				)}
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
			<OfferReviewSetupDialog
				team={offering}
				practices={practices.data ?? []}
				pending={offer.isPending}
				error={offer.isError ? problemDetailOf(offer.error) : null}
				onOffer={(team, practiceIds) =>
					offer.mutate({
						path: { workspaceSlug, teamId: team.id },
						body: { practiceIds: [...practiceIds], requestKey: crypto.randomUUID() },
					})
				}
				onClose={() => setOffering(null)}
			/>
			<WithdrawReviewSetupDialog
				team={withdrawing}
				onConfirm={(team) => withdraw.mutate({ path: { workspaceSlug, teamId: team.id } })}
				onClose={() => setWithdrawing(null)}
			/>
		</>
	);
}
