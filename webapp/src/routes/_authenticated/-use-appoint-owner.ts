import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useDeferredValue, useState } from "react";

import {
	listMembershipsOptions,
	adminGetInstanceOverviewQueryKey,
	adminListWorkspacesQueryKey,
	appointWorkspaceOwnerMutation,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceView } from "@/api/types.gen";
import type { OwnerCandidate } from "@/areas/workspaces/admin/workspaces/AppointOwnerDialog";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { accountName } from "@/lib/account-name";
import { queryLoadState } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemStatusOf,
	stepUpChallengeOf,
	type StepUpChallenge,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { WORKSPACE_ROLE_LABELS } from "@/lib/workspace-roles";

export function useAppointOwner(onAppointed: () => void) {
	const queryClient = useQueryClient();
	const [target, setTarget] = useState<AdminWorkspaceView | null>(null);
	const [search, setSearch] = useState("");
	const deferredSearch = useDeferredValue(search.trim());
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	const membersOptions = listMembershipsOptions({
		path: { workspaceSlug: target?.workspaceSlug ?? "" },
		query: {
			active: true,
			size: 20,
			sort: ["name,asc"],
			q: hasText(deferredSearch) ? deferredSearch : undefined,
		},
	});
	const members = useQuery({ ...membersOptions, enabled: target !== null });
	const candidates: OwnerCandidate[] = (members.data?.content ?? []).map((member) => ({
		accountId: member.account.id,
		name: accountName(member.account),
		logins: member.account.identities.map((identity) => identity.login).filter(hasText),
		role: WORKSPACE_ROLE_LABELS[member.role],
	}));
	const unlisted = (members.data?.totalElements ?? 0) - candidates.length;

	const close = () => {
		setTarget(null);
		setSearch("");
		appointOwner.reset();
	};

	const refreshOwner = () => {
		void queryClient.invalidateQueries({ queryKey: adminListWorkspacesQueryKey() });
		void queryClient.invalidateQueries({ queryKey: adminGetInstanceOverviewQueryKey() });
		onAppointed();
	};
	const appointOwner = useMutation({
		...appointWorkspaceOwnerMutation(),
		onSuccess: async (_data, variables) => {
			const name =
				candidates.find((candidate) => candidate.accountId === variables.body.accountId)?.name ??
				"The member";
			toast.success(`${name} is now the owner of ${target?.displayName ?? "the workspace"}.`);
			close();
			// The admin may have appointed themselves, which their own workspace list shows.
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
			await queryClient.invalidateQueries({ queryKey: membersOptions.queryKey });
			refreshOwner();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				// Close the dialog first, so two modal focus traps never stack.
				close();
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				// Someone else appointed an owner: the list then stops offering the appointment.
				refreshOwner();
			}
		},
	});

	return {
		open: (workspace: AdminWorkspaceView) => {
			appointOwner.reset();
			setSearch("");
			setTarget(workspace);
		},
		challenge,
		clearChallenge: () => setChallenge(undefined),
		confirmAccess,
		dialog: {
			workspace: target,
			candidates,
			unlisted,
			state: queryLoadState(members),
			search,
			onSearchChange: setSearch,
			pending: appointOwner.isPending,
			errorMessage:
				appointOwner.isError && !stepUpChallengeOf(appointOwner.error)
					? problemDetailOf(appointOwner.error, "We could not appoint the owner. Try again.")
					: undefined,
			onOpenChange: (open: boolean) => {
				if (!open) {
					close();
				}
			},
			onConfirm: (accountId: string) => {
				if (target !== null) {
					appointOwner.mutate({
						path: { workspaceSlug: target.workspaceSlug },
						body: { accountId },
					});
				}
			},
		},
	};
}
