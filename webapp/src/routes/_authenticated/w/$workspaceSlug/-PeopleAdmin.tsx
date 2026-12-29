import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, getRouteApi, useLinkProps, useRouter } from "@tanstack/react-router";
import { type ComponentProps, type ReactElement, useRef, useState } from "react";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	assignMemberRoleMutation,
	followProviderRoleMutation,
	getAllTeamsOptions,
	listWorkspacePeopleQueryKey,
	getOwnMembershipQueryKey,
	getUsersWithTeamsQueryKey,
	listMembershipsQueryKey,
	listWorkspacesQueryKey,
	removeMemberMutation,
	setMemberHiddenMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	assignMemberRole,
	removeMember as removeMemberRequest,
	setMemberHidden,
} from "@/api/sdk.gen";
import {
	assignableWorkspaceRoles,
	roleChangeAsksFirst,
	type WorkspaceMemberRow,
	type WorkspaceRoleChange,
	workspaceMemberRows,
} from "@/areas/workspaces/admin/members/workspace-members";
import { WorkspaceChangeRoleDialog } from "@/areas/workspaces/admin/members/WorkspaceChangeRoleDialog";
import { WorkspaceMembersPage } from "@/areas/workspaces/admin/members/WorkspaceMembersPage";
import type {
	BulkMemberChange,
	WorkspaceMembersTableView,
} from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { WorkspaceRemoveMemberDialog } from "@/areas/workspaces/admin/members/WorkspaceRemoveMemberDialog";
import { workspaceAdminState } from "@/areas/workspaces/admin/workspace-admin-state";
import { useHiddenContributors } from "@/areas/workspaces/hooks/use-hidden-contributors";
import { HiddenContributors } from "@/areas/workspaces/people/HiddenContributors";
import { PeopleTeams } from "@/areas/workspaces/people/PeopleTeams";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { accountName } from "@/lib/account-name";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { pageParam, useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { WORKSPACE_ROLE_LABELS, type WorkspaceRole } from "@/lib/workspace-roles";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";
import { resetWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { membersRead, viewOf } from "./-members-read";
import type { ManageSearch } from "./-people-search";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/people_/manage");

/** The view as the URL holds it: a value at its default leaves the address. */
function membersSearch(view: WorkspaceMembersTableView) {
	return {
		choice: view.choice,
		q: hasText(view.q) ? view.q : undefined,
		team: view.team === "all" ? undefined : view.team,
		sort: view.sort === "name" ? undefined : view.sort,
		desc: view.desc ? true : undefined,
		page: pageParam(view.page),
		size: view.size === 10 ? undefined : view.size,
	};
}

const REMOVE_MEMBER_KEY = ["workspace-members", "remove"] as const;

// Keep the anchor mounted when a step becomes disabled. Only UI SDK knows whether it can navigate.
function MemberPageLink({
	search,
	...props
}: ComponentProps<"a"> & { search: ReturnType<typeof membersSearch> }) {
	const link = useLinkProps({
		...props,
		to: ".",
		search,
		resetScroll: false,
		activeOptions: { exact: true },
	});
	return <a {...(props.href === undefined ? props : link)} />;
}

export function PeopleAdmin() {
	const params = Route.useParams();
	const search = Route.useSearch();
	return <PeopleAdminView params={params} search={search} />;
}

export function PeopleAdminView({
	params,
	search,
	subject,
}: {
	params: { workspaceSlug: string };
	search: ManageSearch;
	subject?: { accountId: string; name: string; back: ReactElement; actions?: ReactElement };
}) {
	const router = useRouter();
	const { accountId: subjectId, name: subjectName, back } = subject ?? {};
	const teamTree = search.tree === true;
	const setSearch = useSearchState();
	const access = useWorkspaceAccess();
	const {
		adminWorkspaceSlug: workspaceSlug,
		role: readerRole,
		chromeWorkspace,
		administrationWorkspace,
	} = access;
	// Only a GitHub organization or a GitLab group roster sets workspace roles; Slack and Outline set none.
	const providerType = (administrationWorkspace ?? chromeWorkspace)?.providerType;
	const providerLabel =
		providerType === "GITHUB" || providerType === "GITLAB"
			? getProviderLabel(providerType)
			: undefined;
	const { getUserId } = useAuth();
	const [roleChange, setRoleChange] = useState<WorkspaceRoleChange | null>(null);
	// The Role menu the waiting change came from. The dialog opens while focus is still in that menu's
	// closing list, so without it focus would return there.
	const roleChangeTrigger = useRef<HTMLElement>(null);
	const [removal, setRemoval] = useState<WorkspaceMemberRow | null>(null);
	// The Actions menu the removal came from, for the same reason as `roleChangeTrigger`.
	const removalTrigger = useRef<HTMLElement>(null);

	const view = viewOf(search);
	const destination = (page: number) => ({
		to: "." as const,
		search: { ...search, ...membersSearch({ ...view, page: page - 1 }) },
	});

	const team = view.team === "all" ? undefined : view.team;
	const membersQueryOptions = membersRead(workspaceSlug ?? "", view, search, subjectId);
	const membersQuery = useQuery({
		...membersQueryOptions,
		enabled: !teamTree && access.isAdmin && hasText(workspaceSlug),
		// A new search, sort or page of the same workspace and team keeps the rows on screen until
		// it answers; another workspace's or team's members never stand in.
		placeholderData: keepSameSubject({
			workspaceSlug: workspaceSlug ?? "",
			team,
			hidden: search.hidden,
			former: search.former,
			filter: search.choice,
			accountId: subjectId,
		}),
	});
	useQueryReadRefusal(membersQueryOptions.queryKey, membersQuery.isError, membersQuery.error);
	const members = workspaceMemberRows(membersQuery.data?.content ?? []);
	const memberOnPage = (accountId: string) =>
		members.find((row) => row.membership.account.id === accountId);

	const teamsQueryOptions = getAllTeamsOptions({
		path: { workspaceSlug: workspaceSlug ?? "" },
	});
	const teamsQuery = useQuery({
		...teamsQueryOptions,
		enabled: access.isAdmin && hasText(workspaceSlug) && (teamsQueryOptions.enabled ?? true),
	});
	useQueryReadRefusal(teamsQueryOptions.queryKey, teamsQuery.isError, teamsQuery.error);

	const queryClient = useQueryClient();
	const membersKey = listMembershipsQueryKey({
		path: { workspaceSlug: workspaceSlug ?? "" },
	});
	const toggleHidden = useMutation({
		...setMemberHiddenMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => {
			const workspace = { path: { workspaceSlug: submitted } };
			void queryClient.invalidateQueries({ queryKey: listMembershipsQueryKey(workspace) });
			void queryClient.invalidateQueries({ queryKey: listWorkspacePeopleQueryKey(workspace) });
			void queryClient.invalidateQueries({ queryKey: getUsersWithTeamsQueryKey(workspace) });
			// A hidden member is data that a reader may no longer see, so no cached copy waits on the refresh.
			void resetWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
		},
		onError: (error) => {
			toast.error("We could not update visibility in workspace activity", {
				description: problemDetailOf(error),
			});
		},
	});
	// Making, unmaking or removing an owner needs a recent sign-in; the server says so instead of changing it.
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const assignRole = useMutation({
		...assignMemberRoleMutation(),
		// A role for a member who left adds them back, so the outcome says that instead.
		onMutate: (variables) => ({
			rejoins: memberOnPage(variables.body.accountId)?.membership.leftAt != null,
		}),
		onSuccess: (updated, variables, { rejoins }) => {
			toast.success(
				rejoins
					? `${accountName(updated.account)} is back in this workspace`
					: `${accountName(updated.account)}’s role is now ${WORKSPACE_ROLE_LABELS[updated.role]}`,
			);
			void queryClient.invalidateQueries({ queryKey: membersKey });
			if (rejoins) {
				void resetWorkspaceReads(
					queryClient,
					variables.path.workspaceSlug,
					MEMBER_VISIBILITY_READS,
				);
				void queryClient.invalidateQueries({
					queryKey: getUsersWithTeamsQueryKey({ path: { workspaceSlug: workspaceSlug ?? "" } }),
				});
			}
			// The admin may have changed their own role, which the navigation and guards read.
			void queryClient.invalidateQueries({
				queryKey: getOwnMembershipQueryKey({ path: { workspaceSlug: workspaceSlug ?? "" } }),
			});
			// The list says whether the reader is a workspace's only owner.
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not change the role", { description: problemDetailOf(error) });
		},
	});

	const remove = useMutation({
		...filedUnder(REMOVE_MEMBER_KEY, removeMemberMutation()),
		// The server answers with no body, so the outcome names the member from the row it came from.
		onMutate: (variables) => ({
			name: memberOnPage(variables.path.accountId)?.name ?? "the member",
		}),
		onSuccess: (_data, variables, { name }) => {
			void resetWorkspaceReads(queryClient, variables.path.workspaceSlug, MEMBER_VISIBILITY_READS);
			toast.success(`You removed ${name} from this workspace`);
			void queryClient.invalidateQueries({ queryKey: membersKey });
			void queryClient.invalidateQueries({
				queryKey: getUsersWithTeamsQueryKey({ path: { workspaceSlug: workspaceSlug ?? "" } }),
			});
			// The list says whether the reader is a workspace's only owner.
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		},
		onError: (error, _variables, context) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
				return;
			}
			// The dialog closed on confirm, so this toast is the only report (ADR 0027).
			toast.error(`We could not remove ${context?.name ?? "the member"}`, {
				description: problemDetailOf(error),
			});
		},
	});

	const followProvider = useMutation({
		...followProviderRoleMutation(),
		onSuccess: (updated) => {
			toast.success(
				`${accountName(updated.account)}’s role now comes from ${providerLabel ?? "the provider"}`,
				{ description: "It changes at the next sync." },
			);
			void queryClient.invalidateQueries({ queryKey: membersKey });
		},
		onError: (error) => {
			toast.error("We could not change where the role comes from", {
				description: problemDetailOf(error),
			});
		},
	});

	const { mutate: changeHidden } = toggleHidden;
	const { mutate: restoreProviderRole } = followProvider;
	const { mutate: removeMember } = remove;
	// Every removal still out, not only the latest: each of those rows waits until its own settles.
	const removingAccountIds = usePendingMutationIds(REMOVE_MEMBER_KEY, (variables) =>
		pathString(variables, "accountId"),
	);
	// `mutate` is stable and the mutation result is not. A role handler that closed over the result
	// would change every render, so the table would rebuild its columns and close an open role list.
	const { mutate: changeRole } = assignRole;
	const handleToggleHidden = (accountId: string, hidden: boolean) => {
		if (!hasText(workspaceSlug)) {
			return;
		}
		changeHidden(
			{ path: { workspaceSlug, accountId }, body: { hidden } },
			{
				onSuccess: () => {
					toast.success(hidden ? "Hidden from workspace activity" : "Shown in workspace activity", {
						action: {
							label: "Undo",
							onAction: () =>
								changeHidden({ path: { workspaceSlug, accountId }, body: { hidden: !hidden } }),
						},
					});
				},
			},
		);
	};

	const sendRoleChange = ({ accountId, to }: WorkspaceRoleChange) => {
		if (hasText(workspaceSlug)) {
			changeRole({ path: { workspaceSlug }, body: { accountId, role: to } });
		}
	};

	const handleFollowProvider = (member: WorkspaceMemberRow) => {
		if (hasText(workspaceSlug)) {
			restoreProviderRole({ path: { workspaceSlug, accountId: member.membership.account.id } });
		}
	};

	const handleRemove = (member: WorkspaceMemberRow, trigger: HTMLElement) => {
		removalTrigger.current = trigger;
		setRemoval(member);
	};

	const confirmRemoval = (member: WorkspaceMemberRow) => {
		if (hasText(workspaceSlug)) {
			removeMember({ path: { workspaceSlug, accountId: member.membership.account.id } });
		}
	};

	const handleRoleChange = (
		member: WorkspaceMemberRow,
		role: WorkspaceRole,
		trigger: HTMLElement,
	) => {
		const accountId = member.membership.account.id;
		const change: WorkspaceRoleChange = {
			accountId,
			name: member.name,
			from: member.membership.role,
			to: role,
			own: accountId === getUserId(),
			rejoins: member.membership.leftAt !== null,
		};
		if (roleChangeAsksFirst(change)) {
			roleChangeTrigger.current = trigger;
			setRoleChange(change);
		} else {
			sendRoleChange(change);
		}
	};

	// Adding back gives the member the role they had, through the same checks as any role change.
	const handleAddBack = (member: WorkspaceMemberRow, trigger: HTMLElement) =>
		handleRoleChange(member, member.membership.role, trigger);

	const bulk = useMutation({
		mutationFn: async ({
			selected,
			change,
			slug,
		}: {
			selected: readonly WorkspaceMemberRow[];
			change: BulkMemberChange;
			slug: string;
		}) => {
			const path = { workspaceSlug: slug };
			const results = await Promise.allSettled(
				selected.map(async (member) => {
					const accountId = member.membership.account.id;
					switch (change.kind) {
						case "visibility": {
							await setMemberHidden({
								path: { ...path, accountId },
								body: { hidden: change.hidden },
								throwOnError: true,
							});
							break;
						}
						case "role": {
							await assignMemberRole({
								path,
								body: { accountId, role: change.role },
								throwOnError: true,
							});
							break;
						}
						case "remove": {
							await removeMemberRequest({ path: { ...path, accountId }, throwOnError: true });
							break;
						}
					}
					return member;
				}),
			);
			return { slug, results, change };
		},
		onSuccess: ({ change, results, slug }) => {
			const workspace = { path: { workspaceSlug: slug } };
			void queryClient.invalidateQueries({ queryKey: listMembershipsQueryKey(workspace) });
			void queryClient.invalidateQueries({ queryKey: listWorkspacePeopleQueryKey(workspace) });
			void queryClient.invalidateQueries({ queryKey: getOwnMembershipQueryKey(workspace) });
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
			void resetWorkspaceReads(queryClient, slug, MEMBER_VISIBILITY_READS);
			const completed = results.flatMap((result) =>
				result.status === "fulfilled" ? [result.value] : [],
			);
			const refusal = results.find((result) => result.status === "rejected");
			if (refusal !== undefined) {
				toast.error("Some changes could not be saved", {
					description: problemDetailOf(refusal.reason),
				});
			}
			if (completed.length === 0) {
				return;
			}
			toast.success("People updated", {
				action:
					change.kind === "visibility"
						? {
								label: "Undo",
								onAction: () =>
									bulk.mutate({
										selected: completed,
										slug,
										change: { kind: "visibility", hidden: !change.hidden },
									}),
							}
						: undefined,
			});
		},
	});

	const teams = teamsQuery.isError ? [] : (teamsQuery.data ?? []);
	const membersState = queryLoadState(membersQuery);
	const teamsState = queryLoadState(teamsQuery);
	const memberPageRead =
		access.error !== undefined || membersState.status === "error"
			? combinePanelStates([membersState, teamsState])
			: membersState;

	if (!hasText(workspaceSlug) && !access.isLoading && access.error === undefined) {
		return <NoWorkspaceContainer />;
	}

	return (
		<>
			<WorkspaceMembersPage
				workspaceSlug={params.workspaceSlug}
				personName={subjectName}
				backLink={
					back ?? <Link to="/w/$workspaceSlug/people" params={params} search={search.back} />
				}
				viewControl={
					subject ? subject.actions : <PeopleViewControl show={teams.length > 0} tree={teamTree} />
				}
				teamDirectory={
					teamTree ? (
						<TeamDirectory
							workspaceSlug={params.workspaceSlug}
							teams={teams}
							state={teamsState}
							search={search.teamSearch ?? ""}
							onSearch={(teamSearch) => {
								void setSearch(
									(previous) => ({ ...previous, teamSearch: teamSearch || undefined }),
									{ replace: true },
								);
							}}
						/>
					) : undefined
				}
				members={members}
				showChoices={access.hasAdminMembership}
				onBulkChange={
					workspaceSlug === undefined
						? undefined
						: (selected, change) => bulk.mutate({ selected, change, slug: workspaceSlug })
				}
				savingBulk={bulk.isPending}
				grouped={search.grouped === true}
				onGroup={(grouped) => {
					void setSearch((previous) => ({ ...previous, grouped: grouped || undefined }), {
						replace: true,
					});
				}}
				showHidden={search.hidden === true}
				onShowHidden={(hidden) => {
					void setSearch(
						(previous) => ({ ...previous, hidden: hidden || undefined, page: undefined }),
						{ replace: true },
					);
				}}
				showFormer={search.former === true}
				onShowFormer={(former) => {
					void setSearch(
						(previous) => ({
							...previous,
							former: former || undefined,
							choice: undefined,
							page: undefined,
						}),
						{ replace: true },
					);
				}}
				rowCount={membersQuery.data?.totalElements ?? 0}
				teams={teams}
				state={workspaceAdminState(access, memberPageRead)}
				teamsState={teamsState}
				updating={membersQuery.isPlaceholderData}
				onToggleHidden={handleToggleHidden}
				onRoleChange={handleRoleChange}
				assignableRoles={assignableWorkspaceRoles(readerRole)}
				pendingRoleAccountId={
					assignRole.isPending ? assignRole.variables.body.accountId : undefined
				}
				providerLabel={providerLabel}
				onFollowProvider={handleFollowProvider}
				pendingFollowAccountId={
					followProvider.isPending ? followProvider.variables.path.accountId : undefined
				}
				onRemove={handleRemove}
				removingAccountIds={removingAccountIds}
				onAddBack={handleAddBack}
				readerAccountId={getUserId()}
				view={view}
				onViewChange={(patch) => {
					void setSearch(
						(previous) => ({
							...previous,
							...(patch.choice === undefined ? {} : { former: undefined }),
							...membersSearch({
								q: "",
								team: "all",
								sort: "name" as const,
								desc: false,
								page: 0,
								size: 10,
								...previous,
								...patch,
							}),
						}),
						{ replace: true },
					);
				}}
				pageLinks={{
					getHref: (page) => router.buildLocation(destination(page)).href,
					renderLink: (props, { page }) => (
						<MemberPageLink {...props} search={destination(page).search} />
					),
				}}
			>
				{!teamTree && search.hidden === true && (
					<HiddenPeople workspaceSlug={params.workspaceSlug} />
				)}
			</WorkspaceMembersPage>
			<WorkspaceChangeRoleDialog
				change={roleChange}
				onConfirm={sendRoleChange}
				onClose={() => setRoleChange(null)}
				finalFocus={() => roleChangeTrigger.current}
			/>
			<WorkspaceRemoveMemberDialog
				member={removal}
				providerLabel={providerLabel}
				onConfirm={confirmRemoval}
				onClose={() => setRemoval(null)}
				finalFocus={() => removalTrigger.current}
			/>
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</>
	);
}

function TeamDirectory({
	state,
	...teams
}: Parameters<typeof PeopleTeams>[0] & {
	state: ReturnType<typeof queryLoadState>;
}) {
	if (state.status === "loading") {
		return <Skeleton className="h-28 w-full" aria-label="Loading teams" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t load teams" {...state} />;
	}
	return <PeopleTeams {...teams} showUnassigned={false} />;
}

function HiddenPeople({ workspaceSlug }: { workspaceSlug: string }) {
	return <HiddenContributors {...useHiddenContributors(workspaceSlug)} />;
}

function PeopleViewControl({ show, tree }: { show: boolean; tree: boolean }) {
	const setSearch = useSearchState();
	if (!show && !tree) {
		return null;
	}
	return (
		<SegmentedControl
			aria-label="People view"
			value={tree ? "teams" : "people"}
			onValueChange={(next) => {
				void setSearch((previous) => ({ ...previous, tree: next === "teams" || undefined }), {
					replace: true,
				});
			}}
		>
			<SegmentedControlItem value="teams">Teams</SegmentedControlItem>
			<SegmentedControlItem value="people">All people</SegmentedControlItem>
		</SegmentedControl>
	);
}
