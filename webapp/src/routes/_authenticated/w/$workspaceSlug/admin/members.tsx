import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useLinkProps, useRouter } from "@tanstack/react-router";
import { type ComponentProps, useRef, useState } from "react";
import { z } from "zod";
import { copyToClipboard } from "@/lib/clipboard";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { queryLoadState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	getWorkspaceJoinLinkOptions,
	replaceWorkspaceJoinLinkMutation,
	revokeWorkspaceJoinLinkMutation,
	assignMemberRoleMutation,
	followProviderRoleMutation,
	getAllTeamsOptions,
	getOwnMembershipQueryKey,
	getUsersWithTeamsQueryKey,
	listMembershipsQueryKey,
	listWorkspacesQueryKey,
	removeMemberMutation,
	setMemberHiddenMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	assignableWorkspaceRoles,
	roleChangeAsksFirst,
	type WorkspaceMemberRow,
	type WorkspaceRoleChange,
	workspaceMemberRows,
} from "@/areas/workspaces/admin/members/workspace-members";
import { WorkspaceChangeRoleDialog } from "@/areas/workspaces/admin/members/WorkspaceChangeRoleDialog";
import { WorkspaceMembersPage } from "@/areas/workspaces/admin/members/WorkspaceMembersPage";
import type { WorkspaceMembersTableView } from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { WorkspaceRemoveMemberDialog } from "@/areas/workspaces/admin/members/WorkspaceRemoveMemberDialog";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess, workspaceAdminState } from "@/hooks/use-workspace-access";
import { accountName } from "@/lib/account-name";
import { workspaceAdminHead } from "@/lib/page-title";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { pageParam, useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { WORKSPACE_ROLE_LABELS, type WorkspaceRole } from "@/lib/workspace-roles";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";
import { resetWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { membersRead, viewOf } from "./-members-read";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/members")({
	head: workspaceAdminHead(PAGE_LABELS.members),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	validateSearch: z.object({
		q: z.coerce.string().max(200).optional().catch(undefined),
		team: z.coerce.string().optional().catch(undefined),
		sort: z.enum(["name", "username"]).optional().catch(undefined),
		desc: z
			.union([z.boolean(), z.enum(["true", "false"]).transform((value) => value === "true")])
			.optional()
			.catch(undefined),
		page: z.coerce.number().int().min(0).optional().catch(undefined),
		size: z.coerce
			.number()
			.refine((value) => [10, 20, 30, 40, 50].includes(value))
			.optional()
			.catch(undefined),
	}),
	// The loader reads the validated search from here: parsing the address in the split loader would
	// pull the search schema out of the entry chunk into a chunk of its own.
	beforeLoad: ({ search }) => ({ membersSearch: search }),
	// No loader deps: a search, sort or page change is a search change on this page, which reads the
	// new rows itself and keeps the current ones on screen meanwhile.
	loader: ({ context, params }) => {
		if (!context.workspace && !context.administrationWorkspace) {
			return;
		}
		const view = viewOf(context.membersSearch);
		prefetchPageRead(context.queryClient, membersRead(params.workspaceSlug, view));
		prefetchPageRead(
			context.queryClient,
			getAllTeamsOptions({ path: { workspaceSlug: params.workspaceSlug } }),
		);
	},
	component: AdminMembersContainer,
});

/** The view as the URL holds it: a value at its default leaves the address. */
function membersSearch(view: WorkspaceMembersTableView) {
	return {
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

function AdminMembersContainer() {
	const router = useRouter();
	const search = Route.useSearch();
	const params = Route.useParams();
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
		search: membersSearch({ ...view, page: page - 1 }),
	});

	const team = view.team === "all" ? undefined : view.team;
	const membersQueryOptions = membersRead(workspaceSlug ?? "", view);
	const membersQuery = useQuery({
		...membersQueryOptions,
		enabled: hasText(workspaceSlug),
		// A new search, sort or page of the same workspace and team keeps the rows on screen until
		// it answers; another workspace's or team's members never stand in.
		placeholderData: keepSameSubject({ workspaceSlug: workspaceSlug ?? "", team }),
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
		enabled: Boolean(workspaceSlug) && (teamsQueryOptions.enabled ?? true),
	});
	useQueryReadRefusal(teamsQueryOptions.queryKey, teamsQuery.isError, teamsQuery.error);

	const queryClient = useQueryClient();
	const linkPath = { workspaceSlug: params.workspaceSlug };
	const linkOptions = getWorkspaceJoinLinkOptions({ path: linkPath });
	const invitation = useQuery({
		...linkOptions,
		enabled: hasText(workspaceSlug),
		gcTime: 0,
		staleTime: 0,
	});
	const refreshLink = async () => queryClient.resetQueries({ queryKey: linkOptions.queryKey });
	const replaceLink = useMutation({
		...replaceWorkspaceJoinLinkMutation(),
		gcTime: 0,
		onSettled: refreshLink,
		onError: (error) =>
			toast.error("We could not confirm the new invitation.", {
				description: problemDetailOf(error),
			}),
	});
	const revokeLink = useMutation({
		...revokeWorkspaceJoinLinkMutation(),
		onSettled: refreshLink,
		onError: (error) => {
			if (problemStatusOf(error) !== 404) {
				toast.error("We could not confirm that the link was revoked.", {
					description: problemDetailOf(error),
				});
			}
		},
	});
	function invitationState(): ComponentProps<typeof WorkspaceMembersPage>["invitation"] {
		if (!hasText(workspaceSlug) || invitation.data?.available === false) {
			return undefined;
		}
		if (invitation.isError) {
			return {
				status: "error",
				retry: () => {
					void invitation.refetch();
				},
			};
		}
		if (invitation.isPending) {
			return { status: "loading" };
		}
		const { token } = invitation.data;
		return {
			status: "ready",
			pending: replaceLink.isPending || revokeLink.isPending || invitation.isFetching,
			copy:
				token === undefined
					? undefined
					: () =>
							copyToClipboard(
								`${window.location.origin}/join/${encodeURIComponent(params.workspaceSlug)}#${token}`,
								"Invitation link copied",
							),
			replace: () => replaceLink.mutate({ path: linkPath }),
			revoke: () => revokeLink.mutate({ path: linkPath }),
		};
	}

	const membersKey = listMembershipsQueryKey({
		path: { workspaceSlug: workspaceSlug ?? "" },
	});
	const toggleHidden = useMutation({
		...setMemberHiddenMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => {
			const workspace = { path: { workspaceSlug: submitted } };
			void queryClient.invalidateQueries({ queryKey: listMembershipsQueryKey(workspace) });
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
		onSuccess: (updated, _variables, { rejoins }) => {
			toast.success(
				rejoins
					? `${accountName(updated.account)} is back in this workspace`
					: `${accountName(updated.account)}’s role is now ${WORKSPACE_ROLE_LABELS[updated.role]}`,
			);
			void queryClient.invalidateQueries({ queryKey: membersKey });
			if (rejoins) {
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
		onSuccess: (_data, _variables, { name }) => {
			toast.success(`You removed ${name} from this workspace`, {
				description: hasText(invitation.data?.token)
					? "The invitation link no longer works. You can create a new link on this page."
					: undefined,
			});
			void refreshLink();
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
		changeHidden({ path: { workspaceSlug, accountId }, body: { hidden } });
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

	const teams = teamsQuery.isError ? [] : (teamsQuery.data ?? []);

	if (!hasText(workspaceSlug) && !access.isLoading && access.error === undefined) {
		return <NoWorkspaceContainer />;
	}

	return (
		<>
			<WorkspaceMembersPage
				invitation={invitationState()}
				workspaceSlug={params.workspaceSlug}
				members={members}
				rowCount={membersQuery.data?.totalElements ?? 0}
				teams={teams}
				state={workspaceAdminState(access, queryLoadState(membersQuery))}
				teamsState={queryLoadState(teamsQuery)}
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
						(previous) =>
							membersSearch({
								q: "",
								team: "all",
								sort: "name" as const,
								desc: false,
								page: 0,
								size: 10,
								...previous,
								...patch,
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
			/>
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
