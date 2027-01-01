import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import {
	useDeferredValue,
	useEffect,
	useEffectEvent,
	useLayoutEffect,
	useRef,
	useState,
} from "react";
import { z } from "zod";
import { accountStatusLabel } from "@/components/patterns/access/account-status";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";

import {
	adminListUsersInfiniteOptions,
	adminRevokeUserSessionsMutation,
	adminUpdateUserStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import { adminUpdateUser, setOrganizationAdmin } from "@/api/sdk.gen";
import type { AdminAccountView } from "@/api/types.gen";
import {
	APP_ROLE_LABELS,
	type AdminScope,
	hasAdminRole,
} from "@/areas/accounts/admin/users/account-labels";
import { AccountStatusDialog } from "@/areas/accounts/admin/users/AccountStatusDialog";
import { AdminUsersTable } from "@/areas/accounts/admin/users/AdminUsersTable";
import { ChangeRoleDialog } from "@/areas/accounts/admin/users/ChangeRoleDialog";
import { ForceSignOutDialog } from "@/areas/accounts/admin/users/ForceSignOutDialog";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { organizationAdminHead } from "@/lib/page-title";
import {
	problemIsRetryable,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import { useAuth } from "@/runtime/auth/AuthContext";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const PAGE_SIZE = 25;

export const Route = createFileRoute("/_authenticated/admin/users")({
	head: organizationAdminHead(PAGE_LABELS.users),
	validateSearch: z.object({ q: z.string().max(200).optional().catch(undefined) }),
	component: AdminUsersPage,
});

type DialogTarget = { user: AdminAccountView } | null;
interface RoleTarget {
	user: AdminAccountView;
	scope: AdminScope;
}

function AdminUsersPage() {
	const queryClient = useQueryClient();
	const { getUserId, isAppAdmin } = useAuth();
	const navigate = useNavigate({ from: Route.fullPath });
	const search = Route.useSearch().q ?? "";
	const userId = getUserId();
	const currentUserId = userId == null ? undefined : Number(userId);

	const deferredSearch = useDeferredValue(search);

	const [roleTarget, setRoleTarget] = useState<RoleTarget | null>(null);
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
	const roleOnScreen = useRef<RoleTarget | null>(null);
	useLayoutEffect(() => {
		roleOnScreen.current = roleTarget;
	}, [roleTarget]);

	const listOptions = adminListUsersInfiniteOptions({ query: { size: PAGE_SIZE } });
	const listQuery = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
	});
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, listQuery.fetchStatus);
	const list = infiniteListState(
		listQuery,
		(pages) => ({
			users: pages.flatMap((page) => page.content),
		}),
		pausedNextPage,
	);
	const loaded = list.status === "ready" ? list : undefined;
	const allUsers = loaded?.users ?? [];

	// A refused read takes back the accounts it listed, so an open action on one of them goes with
	// them. Clearing the targets, rather than hiding them, keeps a later read from bringing them back.
	if (
		list.status === "error" &&
		!problemIsRetryable(list.error) &&
		(roleTarget !== null || signOutTarget !== null || statusDialog !== null)
	) {
		setRoleTarget(null);
		setSignOutTarget(null);
		setStatusDialog(null);
	}

	const term = deferredSearch.trim().toLowerCase();

	// Search filters loaded rows, so it reads every page. It stops at a failure until the reader
	// retries, and waits for a refresh of the loaded pages to finish.
	const searchContinues =
		term !== "" &&
		loaded !== undefined &&
		loaded.hasMore &&
		!loaded.isLoadingMore &&
		loaded.isRefreshing !== true &&
		loaded.loadMoreError === undefined &&
		loaded.refreshFailure === undefined;
	const continueSearch = useEffectEvent(() => loaded?.onLoadMore());
	useEffect(() => {
		if (searchContinues) {
			continueSearch();
		}
	}, [searchContinues]);

	const filteredUsers = term
		? allUsers.filter((u) =>
				[
					u.displayName,
					u.primaryEmail,
					APP_ROLE_LABELS[u.appRole],
					u.organizationAdmin ? "Organization admin" : "",
					accountStatusLabel(u.status),
					String(u.id ?? ""),
				]
					.filter(Boolean)
					.some((field) => field?.toLowerCase().includes(term) === true),
			)
		: allUsers;

	const invalidateList = async () =>
		queryClient.invalidateQueries({
			queryKey: listOptions.queryKey,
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
		mutationFn: async (target: RoleTarget) => {
			const { user, scope } = target;
			if (user.id == null) {
				throw new Error("Missing account ID");
			}
			const path = { id: user.id };
			const granted = !hasAdminRole(user, scope);
			if (scope === "organization") {
				await setOrganizationAdmin({ path, body: { granted }, throwOnError: true });
				return granted ? "Organization admin granted." : "Organization admin revoked.";
			}
			const appRole = granted ? "APP_ADMIN" : "USER";
			await adminUpdateUser({ path, body: { appRole }, throwOnError: true });
			return `Role updated to ${APP_ROLE_LABELS[appRole]}`;
		},
		onSuccess: async (message, target) => {
			await invalidateList();
			setRoleTarget((current) => (current === target ? null : current));
			toast.success(message);
		},
		onError: (error, target) => {
			if (roleOnScreen.current !== target) {
				toast.error(problemDetailOf(error, "We could not update the role. Try again."));
				return;
			}
			openConfirmAccess(error);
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
			toast.error(problemDetailOf(error, "We could not sign the account out. Try again."));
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

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS.users}
				description={
					isAppAdmin
						? "Change administrator roles, end sessions, or block sign-in. Workspace roles stay the same."
						: "End sessions or block sign-in. Workspace roles stay the same."
				}
			/>

			<div className="w-full sm:max-w-sm">
				<Label htmlFor="admin-users-search" className="sr-only">
					Search accounts
				</Label>
				<SearchInput
					id="admin-users-search"
					placeholder="Name, email, ID, role, or status…"
					value={search}
					onChange={(event) => {
						void navigate({
							search: { q: event.target.value || undefined },
							replace: true,
							resetScroll: false,
						});
					}}
				/>
			</div>

			<AdminUsersTable
				users={filteredUsers}
				state={list}
				hasSearch={term !== ""}
				totalLoaded={allUsers.length}
				currentUserId={currentUserId}
				onChangeRole={
					isAppAdmin
						? (user, scope) => {
								updateRole.reset();
								setRoleTarget({ user, scope });
							}
						: undefined
				}
				onForceSignOut={(user) => setSignOutTarget({ user })}
				onChangeStatus={(user) => {
					changeStatus.reset();
					setStatusDialog({ user, open: true });
				}}
			/>

			<ChangeRoleDialog
				scope={roleTarget?.scope ?? "instance"}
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
				onConfirm={() => {
					if (roleTarget?.user.id != null) {
						updateRole.mutate(roleTarget);
					}
				}}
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
		</PageLayout>
	);
}
