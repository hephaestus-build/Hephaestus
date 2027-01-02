import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useDeferredValue, useState } from "react";

import { appointWorkspaceOwnerMutation } from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceView } from "@/api/types.gen";
import { accountName } from "@/domain/people/account-name";
import { queryLoadState } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import type { OwnerCandidate } from "@/modules/organizations/workspaces/AppointOwnerDialog";
import { workspaceRoleLabel } from "@/modules/organizations/workspaces/shared/workspace-roles";
import {
	membersOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";

const CANDIDATE_PAGE_SIZE = 20;

/**
 * The appointment of an owner: the candidates of the chosen workspace, read through its own member
 * list while the dialog is open, and the appointment, which asks for a recent sign-in. The member
 * list keeps only current members with an active account, so a page of members who left or never
 * signed in cannot hide the candidates.
 */
export function useAppointOwner(onAppointed: () => void) {
	const queryClient = useQueryClient();
	const [target, setTarget] = useState<AdminWorkspaceView | null>(null);
	const [search, setSearch] = useState("");
	const deferredSearch = useDeferredValue(search.trim());
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);

	const membersRead = membersOptions(target?.workspaceSlug ?? "", {
		q: hasText(deferredSearch) ? deferredSearch : undefined,
		active: true,
		size: CANDIDATE_PAGE_SIZE,
		sort: ["name,asc"],
	});
	const members = useQuery({ ...membersRead, enabled: target !== null });
	const candidates: OwnerCandidate[] = (members.data?.content ?? []).map((member) => ({
		accountId: member.account.id,
		name: accountName(member.account),
		identities: member.account.identities.map(({ reference }) => reference),
		role: workspaceRoleLabel(member.role),
	}));
	const unlisted = (members.data?.totalElements ?? 0) - candidates.length;

	const close = () => {
		setTarget(null);
		setSearch("");
		appointOwner.reset();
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
			void queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey });
			await queryClient.invalidateQueries({ queryKey: membersRead.queryKey });
			onAppointed();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				// Close the dialog first, so two modal focus traps never stack.
				close();
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				// Someone else appointed an owner: the list then stops offering the appointment.
				onAppointed();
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
