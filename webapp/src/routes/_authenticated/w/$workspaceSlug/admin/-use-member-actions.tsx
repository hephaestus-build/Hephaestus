import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import {
	getPersonQueryKey,
	getWorkspaceJoinLinkOptions,
	getOwnMembershipQueryKey,
	listMembershipsQueryKey,
	listWorkspacesQueryKey,
	removePersonMembershipMutation,
	resetPersonRoleMutation,
	setPersonMembershipMutation,
	updatePersonMutation,
} from "@/api/@tanstack/react-query.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import {
	accountIdOfMemberKey,
	assignableWorkspaceRoles,
	memberKey,
	type MemberAccessRow,
	roleChangeAsksFirst,
	type WorkspaceRoleChange,
} from "@/areas/organizations/membership/admin/members/workspace-members";
import { WorkspaceChangeRoleDialog } from "@/areas/organizations/membership/admin/members/WorkspaceChangeRoleDialog";
import { WorkspaceRemoveMemberDialog } from "@/areas/organizations/membership/admin/members/WorkspaceRemoveMemberDialog";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import {
	isWorkspaceRole,
	type WorkspaceRole,
	workspaceRoleLabel,
} from "@/domain/workspaces/workspace-roles";
import {
	filedUnder,
	pathString,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";
import {
	invalidateWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";

export function useMemberActions({
	workspaceSlug,
	readerRole,
	hasRoster,
	members,
}: {
	workspaceSlug?: string;
	readerRole?: string;
	hasRoster?: boolean;
	members: MemberAccessRow[];
}) {
	const queryClient = useQueryClient();
	const accessKey = ["workspace-members", workspaceSlug, "access"] as const;
	const { getUserId } = useAuth();
	const [roleChange, setRoleChange] = useState<WorkspaceRoleChange | null>(null);
	// The Role menu the waiting change came from. The dialog opens while focus is still in that menu's
	// closing list, so without it focus would return there.
	const roleChangeTrigger = useRef<HTMLElement>(null);
	const [removal, setRemoval] = useState<MemberAccessRow | null>(null);
	// The Actions menu the removal came from, for the same reason as `roleChangeTrigger`.
	const removalTrigger = useRef<HTMLElement>(null);

	const memberOnPage = (accountId: string) =>
		members.find((row) => row.membership.account.id === accountId);

	const refreshMembership = (slug: string, accountId: string) => {
		void queryClient.invalidateQueries({
			queryKey: listMembershipsQueryKey({ path: { workspaceSlug: slug } }),
		});
		void queryClient.invalidateQueries({
			queryKey: getPersonQueryKey({
				path: { workspaceSlug: slug, personKey: memberKey(accountId) },
			}),
		});
	};
	const toggleHidden = useMutation({
		...updatePersonMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted, personKey } }) => {
			refreshMembership(submitted, accountIdOfMemberKey(personKey));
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
		...filedUnder(accessKey, setPersonMembershipMutation()),
		// The server answers with no body, so the outcome names the member from the row it came from.
		// A role for a member who left adds them back, so the outcome says that instead.
		onMutate: (variables) => {
			const member = memberOnPage(accountIdOfMemberKey(variables.path.personKey));
			return {
				name: member?.name ?? "the member",
				rejoins: member?.membership.leftAt != null,
			};
		},
		onSuccess: (_data, { path, body }, { name, rejoins }) => {
			toast.success(
				rejoins
					? `${name} is back in this workspace`
					: `${name}’s role is now ${workspaceRoleLabel(body.role)}`,
			);
			refreshMembership(path.workspaceSlug, accountIdOfMemberKey(path.personKey));
			if (rejoins) {
				void resetWorkspaceReads(queryClient, path.workspaceSlug, MEMBER_VISIBILITY_READS);
			} else {
				void invalidateWorkspaceReads(
					queryClient,
					path.workspaceSlug,
					new Set(["getPerson", "listPeople"]),
				);
			}
			// The admin may have changed their own role, which the navigation and guards read.
			void queryClient.invalidateQueries({
				queryKey: getOwnMembershipQueryKey({ path: { workspaceSlug: path.workspaceSlug } }),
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
		...filedUnder(accessKey, removePersonMembershipMutation()),
		onMutate: (variables) => ({
			name: memberOnPage(accountIdOfMemberKey(variables.path.personKey))?.name ?? "the member",
		}),
		onSuccess: (_data, { path }, { name }) => {
			const link = getWorkspaceJoinLinkOptions({ path: { workspaceSlug: path.workspaceSlug } });
			const invitation = queryClient.getQueryData(link.queryKey);
			toast.success(`You removed ${name} from this workspace`, {
				description: hasText(invitation?.token)
					? "The invitation link no longer works. You can create a new link in Members."
					: undefined,
			});
			void queryClient.resetQueries({ queryKey: link.queryKey });
			void resetWorkspaceReads(queryClient, path.workspaceSlug, MEMBER_VISIBILITY_READS);
			refreshMembership(path.workspaceSlug, accountIdOfMemberKey(path.personKey));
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
		...resetPersonRoleMutation(),
		onMutate: (variables) => ({
			name: memberOnPage(accountIdOfMemberKey(variables.path.personKey))?.name ?? "the member",
		}),
		onSuccess: (_data, { path }, { name }) => {
			toast.success(`${name}’s role now follows the roster`, {
				description: "It changes at the next sync.",
			});
			refreshMembership(path.workspaceSlug, accountIdOfMemberKey(path.personKey));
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
	// A role assignment can add a removed member back. Keep both controls locked across navigation.
	const pendingAccountIds = usePendingMutationIds(accessKey, (variables) => {
		const personKey = pathString(variables, "personKey");
		return personKey === undefined ? undefined : accountIdOfMemberKey(personKey);
	});
	// `mutate` is stable and the mutation result is not. A role handler that closed over the result
	// would change every render, so the table would rebuild its columns and close an open role list.
	const { mutate: changeRole } = assignRole;
	const handleToggleHidden = (accountId: string, hidden: boolean) => {
		if (!hasText(workspaceSlug)) {
			return;
		}
		changeHidden({ path: { workspaceSlug, personKey: memberKey(accountId) }, body: { hidden } });
	};

	const sendRoleChange = ({ accountId, to }: WorkspaceRoleChange) => {
		if (hasText(workspaceSlug)) {
			changeRole({ path: { workspaceSlug, personKey: memberKey(accountId) }, body: { role: to } });
		}
	};

	const handleFollowProvider = (member: MemberAccessRow) => {
		if (hasText(workspaceSlug)) {
			const personKey = memberKey(member.membership.account.id);
			restoreProviderRole({ path: { workspaceSlug, personKey } });
		}
	};

	const handleRemove = (member: MemberAccessRow, trigger: HTMLElement) => {
		removalTrigger.current = trigger;
		setRemoval(member);
	};

	const confirmRemoval = (member: MemberAccessRow) => {
		if (hasText(workspaceSlug)) {
			const personKey = memberKey(member.membership.account.id);
			removeMember({ path: { workspaceSlug, personKey } });
		}
	};

	const handleRoleChange = (member: MemberAccessRow, role: WorkspaceRole, trigger: HTMLElement) => {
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
	const handleAddBack = (member: MemberAccessRow, trigger: HTMLElement) => {
		const { role } = member.membership;
		if (isWorkspaceRole(role)) {
			handleRoleChange(member, role, trigger);
		}
	};

	return {
		controls: {
			onToggleHidden: handleToggleHidden,
			onRoleChange: handleRoleChange,
			assignableRoles: assignableWorkspaceRoles(readerRole),
			hasRoster,
			onFollowProvider: handleFollowProvider,
			pendingFollowAccountId: followProvider.isPending
				? accountIdOfMemberKey(followProvider.variables.path.personKey)
				: undefined,
			onRemove: handleRemove,
			pendingAccountIds,
			onAddBack: handleAddBack,
			readerAccountId: getUserId(),
		},
		dialogs: (
			<>
				<WorkspaceChangeRoleDialog
					change={roleChange}
					onConfirm={sendRoleChange}
					onClose={() => setRoleChange(null)}
					finalFocus={() => roleChangeTrigger.current}
				/>
				<WorkspaceRemoveMemberDialog
					member={removal}
					hasRoster={hasRoster}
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
		),
	};
}
