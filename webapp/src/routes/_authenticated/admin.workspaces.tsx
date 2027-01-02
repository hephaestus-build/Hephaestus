import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { lazy, useDeferredValue, useState } from "react";
import { z } from "zod";
import { AccountRef } from "@/domain/items/AccountRef";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	adminListWorkspacesOptions,
	listEmergencyAccessOptions,
	appointWorkspaceOwnerMutation,
	listMembershipsOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceView } from "@/api/types.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { AdminWorkspacesTable } from "@/areas/organizations/workspaces/admin/workspaces/AdminWorkspacesTable";
import type {
	AppointOwnerDialogProps,
	OwnerCandidate,
} from "@/areas/organizations/workspaces/admin/workspaces/AppointOwnerDialog";
import { EmergencyAccessHistory } from "@/areas/organizations/workspaces/admin/workspaces/EmergencyAccessHistory";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { accountName } from "@/domain/people/account-name";
import { workspaceRoleLabel } from "@/domain/workspaces/workspace-roles";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const AppointOwnerDialog = lazy(async () => {
	const [{ AppointOwnerDialog: Dialog }, { candidateLabels }] = await Promise.all([
		import("@/areas/organizations/workspaces/admin/workspaces/AppointOwnerDialog"),
		import("@/domain/items/candidate-labels"),
	]);
	function OwnerDialog(props: Omit<AppointOwnerDialogProps, "identityLabels">) {
		return <Dialog {...props} identityLabels={candidateLabels} />;
	}
	return { default: OwnerDialog };
});

export const Route = createFileRoute("/_authenticated/admin/workspaces")({
	head: organizationAdminHead(PAGE_LABELS["instance-workspaces"]),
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
	const list = retainedRead(listQuery);
	const all: AdminWorkspaceView[] = list.data ?? [];

	const [team, setTeam] = useState<number>();
	const selected = all.find((w) => w.id === team)?.id;
	const historyOptions = listEmergencyAccessOptions({ path: { workspaceId: selected ?? 0 } });
	const history = useQuery({
		...historyOptions,
		enabled: selected !== undefined,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(historyOptions.queryKey, history.isError, history.error);

	const term = deferredSearch.trim().toLowerCase();
	const workspaces = term
		? all.filter((ws) =>
				[ws.displayName, ws.workspaceSlug, ws.accountLogin, ws.ownerLogin, ws.status]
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
				title={PAGE_LABELS["instance-workspaces"]}
				description="View the workspaces in this organization, their owners and their status."
			/>

			<div className="w-full sm:max-w-sm">
				<Label htmlFor="admin-workspaces-search" className="sr-only">
					Search workspaces
				</Label>
				<SearchInput
					id="admin-workspaces-search"
					placeholder="Search by name, short name, account, owner, or status…"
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

			<AdminWorkspacesTable
				AccountRef={AccountRef}
				workspaces={workspaces}
				state={list.state}
				hasSearch={term.length > 0}
				onAppointOwner={appoint.open}
			/>

			{all.length > 0 && (
				<EmergencyAccessHistory
					teams={all}
					selected={selected}
					onSelect={setTeam}
					history={panelState(history, (grants) => ({ status: "ready" as const, grants }))}
				/>
			)}
			<LoadOnOpen open={appoint.dialog.workspace !== null}>
				<AppointOwnerDialog {...appoint.dialog} />
			</LoadOnOpen>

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
