import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { Building2 } from "lucide-react";
import { useDeferredValue, useState } from "react";
import { z } from "zod";

import {
	adminListWorkspacesOptions,
	appointWorkspaceOwnerMutation,
	listMembershipsOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceView } from "@/api/types.gen";
import { accountName } from "@/areas/accounts/admin/users/account-labels";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { WORKSPACE_ROLE_LABELS } from "@/areas/workspaces/admin/members/workspace-members";
import { AdminWorkspacesTable } from "@/areas/workspaces/admin/workspaces/AdminWorkspacesTable";
import {
	AppointOwnerDialog,
	type OwnerCandidate,
} from "@/areas/workspaces/admin/workspaces/AppointOwnerDialog";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { instanceAdminHead } from "@/lib/page-title";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/workspaces")({
	head: instanceAdminHead("Workspaces"),
	validateSearch: z.object({ q: z.string().max(200).optional().catch(undefined) }),
	component: AdminWorkspacesPage,
});

function AdminWorkspacesPage() {
	const navigate = useNavigate({ from: Route.fullPath });
	const search = Route.useSearch().q ?? "";
	const deferredSearch = useDeferredValue(search);

	const listOptions = adminListWorkspacesOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	// A retryable failed refresh keeps the workspaces this key last read, with the failure beside
	// them. A refusal, or a read that never succeeded, shows none.
	const retained = listQuery.isRefetchError && queryErrorIsRetryable(listQuery.error);
	const failed = listQuery.isError && !retained;
	const failure = {
		error: listQuery.error,
		pending: listQuery.isFetching,
		onRetry: () => {
			void listQuery.refetch();
		},
	};
	const all: AdminWorkspaceView[] = failed ? [] : (listQuery.data ?? []);

	const term = deferredSearch.trim().toLowerCase();
	const workspaces = term
		? all.filter((ws) =>
				[
					ws.displayName,
					ws.workspaceSlug,
					ws.accountLogin,
					ws.ownerLogin,
					ws.status,
					ws.providerType,
				]
					.filter(Boolean)
					.some((field) => field?.toLowerCase().includes(term) === true),
			)
		: all;

	const appoint = useAppointOwner(() => {
		void listQuery.refetch();
	});

	return (
		<PageLayout>
			<PageHeader
				icon={<Building2 />}
				title="Workspaces"
				description="View every workspace on this instance, with its owner and status."
			/>

			<InputGroup className="w-full sm:max-w-sm">
				<Label htmlFor="admin-workspaces-search" className="sr-only">
					Search workspaces
				</Label>
				<InputGroupAddon>
					<Building2 aria-hidden />
				</InputGroupAddon>
				<InputGroupInput
					id="admin-workspaces-search"
					type="search"
					placeholder="Search by name, short name, owner, provider, or status…"
					value={search}
					onChange={(event) => {
						void navigate({
							search: { q: event.target.value || undefined },
							replace: true,
							resetScroll: false,
						});
					}}
				/>
			</InputGroup>

			<AdminWorkspacesTable
				workspaces={workspaces}
				loading={listQuery.isLoading}
				loadFailure={failed ? failure : undefined}
				refreshFailure={retained ? failure : undefined}
				hasSearch={term.length > 0}
				onAppointOwner={appoint.open}
			/>

			<AppointOwnerDialog {...appoint.dialog} />

			<ConfirmAccessDialog
				open={appoint.challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						appoint.clearChallenge();
					}
				}}
				maxAgeSeconds={appoint.challenge?.maxAgeSeconds}
				{...appoint.confirmAccess}
			/>
		</PageLayout>
	);
}

const CANDIDATE_PAGE_SIZE = 20;

/**
 * The appointment of an owner: the candidates of the chosen workspace, read through its own member
 * list while the dialog is open, and the appointment, which asks for a recent sign-in. The member
 * list keeps only current members with an active account, so a page of members who left or never
 * signed in cannot hide the candidates.
 */
function useAppointOwner(onAppointed: () => void) {
	const queryClient = useQueryClient();
	const [target, setTarget] = useState<AdminWorkspaceView | null>(null);
	const [search, setSearch] = useState("");
	const deferredSearch = useDeferredValue(search.trim());
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	const membersOptions = listMembershipsOptions({
		path: { workspaceSlug: target?.workspaceSlug ?? "" },
		query: {
			q: hasText(deferredSearch) ? deferredSearch : undefined,
			active: true,
			size: CANDIDATE_PAGE_SIZE,
			sort: ["name,asc"],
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
		confirmAccess: {
			providers: confirmAccess.providers,
			loading: confirmAccess.loading,
			error: confirmAccess.error,
			onRetry: confirmAccess.retry,
			retrying: confirmAccess.retrying,
			onSignIn: confirmAccess.signIn,
		},
		dialog: {
			workspace: target,
			candidates,
			unlisted,
			loading: members.isLoading,
			loadFailure: members.isError
				? {
						error: members.error,
						pending: members.isFetching,
						onRetry: () => {
							void members.refetch();
						},
					}
				: undefined,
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
