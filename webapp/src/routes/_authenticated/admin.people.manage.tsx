import { useMutation, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { ShieldCheck, ShieldOff } from "lucide-react";
import { useLayoutEffect, useRef, useState } from "react";
import { accountSearch } from "@/areas/accounts/admin/users/account-search";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";
import { useAdminAccounts } from "./-use-admin-accounts";

import {
	adminRevokeUserSessionsMutation,
	adminUpdateUserMutation,
	adminUpdateUserStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import type { AdminAccountView } from "@/api/types.gen";
import { APP_ROLE_LABELS, type AppRole } from "@/areas/accounts/admin/users/account-labels";
import { AccountStatusDialog } from "@/areas/accounts/admin/users/AccountStatusDialog";
import { AdminAccounts } from "@/areas/accounts/admin/users/AdminAccounts";
import { ChangeRoleDialog } from "@/areas/accounts/admin/users/ChangeRoleDialog";
import { ForceSignOutDialog } from "@/areas/accounts/admin/users/ForceSignOutDialog";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { ManagePage } from "@/components/patterns/page/ManagePage";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { instanceAdminHead } from "@/lib/page-title";
import {
	problemIsRetryable,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";

export const Route = createFileRoute("/_authenticated/admin/people/manage")({
	head: instanceAdminHead("Manage people"),
	validateSearch: accountSearch,
	component: ManagePeople,
});

type DialogTarget = { user: AdminAccountView } | null;

function ManagePeople() {
	const queryClient = useQueryClient();
	const { q, group } = Route.useSearch();
	const { queryKey, accounts } = useAdminAccounts({ q, group });
	const [roleTarget, setRoleTarget] = useState<DialogTarget>(null);
	const [signOutTarget, setSignOutTarget] = useState<DialogTarget>(null);
	// The block dialog keeps its account while it animates closed, so its words do not flip mid-close.
	const [statusDialog, setStatusDialog] = useState<{
		user: AdminAccountView;
		open: boolean;
	} | null>(null);
	const statusTarget = statusDialog?.open === true ? statusDialog : null;
	// Closes the dialog only if it still shows the account whose change settled.
	const closeStatusDialogFor = (id: number) =>
		setStatusDialog((dialog) => (dialog?.user.id === id ? { ...dialog, open: false } : dialog));
	// The role dialog on screen, read when a change settles (ADR 0027). A layout effect updates it in
	// the commit itself, so a change that settles right after a dismissal does not see the old one.
	const roleOnScreen = useRef<DialogTarget>(null);
	useLayoutEffect(() => {
		roleOnScreen.current = roleTarget;
	}, [roleTarget]);

	// A refused read takes back the accounts it listed, so an open action on one of them goes with
	// them. Clearing the targets, rather than hiding them, keeps a later read from bringing them back.
	if (
		accounts.state.status === "error" &&
		!problemIsRetryable(accounts.state.error) &&
		(roleTarget !== null || signOutTarget !== null || statusDialog !== null)
	) {
		setRoleTarget(null);
		setSignOutTarget(null);
		setStatusDialog(null);
	}

	const invalidateList = async () =>
		queryClient.invalidateQueries({
			queryKey,
			exact: true,
		});

	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	// Close the initiating dialog before step-up to avoid stacking modal focus traps.
	const openConfirmAccess = (error: unknown): boolean => {
		const stepUp = stepUpChallengeOf(error);
		if (!stepUp) {
			return false;
		}
		setRoleTarget(null);
		setSignOutTarget(null);
		setStatusDialog(null);
		setChallenge(stepUp);
		return true;
	};

	const updateRole = useMutation({
		...adminUpdateUserMutation(),
		onSuccess: async () => {
			await invalidateList();
			setRoleTarget(null);
		},
		onError: (error, variables) => {
			if (openConfirmAccess(error)) {
				return;
			}
			// An open dialog shows the refusal itself; one the reader closed while it saved cannot.
			if (roleOnScreen.current?.user.id !== variables.path.id) {
				toast.error(problemDetailOf(error, "We could not update the role. Try again."));
			}
		},
	});

	const forceSignOut = useMutation({
		...adminRevokeUserSessionsMutation(),
		onSuccess: (data) => {
			const count = data.revoked;
			toast.success(
				count === 0
					? "No active sessions to sign out."
					: `Revoked ${count} session${count === 1 ? "" : "s"}.`,
			);
			setSignOutTarget(null);
		},
		onError: (error) => {
			if (openConfirmAccess(error)) {
				return;
			}
			toast.error(problemDetailOf(error, "We could not sign the user out. Try again."));
			setSignOutTarget(null);
		},
	});

	const changeStatus = useMutation({
		...adminUpdateUserStatusMutation(),
		onSuccess: async (account, variables) => {
			toast.success(
				account.status === "BLOCKED"
					? `${firstNonBlank(account.displayName) ?? "The account"} is blocked and signed out everywhere.`
					: `${firstNonBlank(account.displayName) ?? "The account"} can sign in again.`,
			);
			closeStatusDialogFor(variables.path.id);
			await invalidateList();
		},
		onError: (error, variables) => {
			if (openConfirmAccess(error)) {
				return;
			}
			toast.error(problemDetailOf(error, "We could not change the account. Try again."));
			closeStatusDialogFor(variables.path.id);
		},
	});

	const handleConfirmSignOut = () => {
		const id = signOutTarget?.user.id;
		if (id == null) {
			return;
		}
		forceSignOut.mutate({ path: { id } });
	};

	const handleConfirmRole = (user: AdminAccountView, nextRole: AppRole) => {
		if (user.id == null) {
			return;
		}
		updateRole.mutate(
			{ path: { id: user.id }, body: { appRole: nextRole } },
			{
				onSuccess: () => {
					toast.success(`Role updated to ${APP_ROLE_LABELS[nextRole]}`);
				},
			},
		);
	};

	return (
		<ManagePage
			title="Manage people"
			backTo={{
				name: PAGE_LABELS.users,
				render: <Link to="/admin/people" search={{ q, group }} hash="manage" resetScroll={false} />,
			}}
		>
			<AdminAccounts
				{...accounts}
				actions={{
					onChangeRole: (user) => {
						updateRole.reset();
						setRoleTarget({ user });
					},
					onForceSignOut: (user) => setSignOutTarget({ user }),
					onChangeStatus: (user) => {
						changeStatus.reset();
						setStatusDialog({ user, open: true });
					},
				}}
			/>
			<ChangeRoleDialog
				icon={roleTarget?.user.appRole === "APP_ADMIN" ? ShieldOff : ShieldCheck}
				user={roleTarget?.user ?? null}
				pending={updateRole.isPending}
				errorMessage={
					updateRole.isError
						? problemDetailOf(updateRole.error, "We could not update the role. Try again.")
						: undefined
				}
				onOpenChange={(open) => {
					if (!open) {
						setRoleTarget(null);
						updateRole.reset();
					}
				}}
				onConfirm={handleConfirmRole}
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

			<ForceSignOutDialog
				user={signOutTarget?.user ?? null}
				open={signOutTarget !== null}
				pending={forceSignOut.isPending}
				onOpenChange={(open) => {
					if (!open) {
						setSignOutTarget(null);
						forceSignOut.reset();
					}
				}}
				onConfirm={handleConfirmSignOut}
			/>

			<AccountStatusDialog
				user={statusDialog?.user ?? null}
				open={statusTarget !== null}
				pending={changeStatus.isPending}
				onOpenChange={(open) => {
					if (!open) {
						setStatusDialog((dialog) => (dialog === null ? null : { ...dialog, open: false }));
						changeStatus.reset();
					}
				}}
				onConfirm={(user) => {
					if (user.id == null) {
						return;
					}
					changeStatus.mutate({
						path: { id: user.id },
						body: { status: user.status === "BLOCKED" ? "ACTIVE" : "BLOCKED" },
					});
				}}
			/>
		</ManagePage>
	);
}
