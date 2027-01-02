import { useQuery } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { lazy, useDeferredValue, useState } from "react";
import { z } from "zod";
import { AccountRef } from "@/domain/items/AccountRef";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import type { AdminWorkspaceView } from "@/api/types.gen";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";
import { AdminWorkspacesTable } from "@/modules/organizations/workspaces/AdminWorkspacesTable";
import { EmergencyAccessHistory } from "@/modules/organizations/workspaces/EmergencyAccessHistory";
import { useAppointOwner } from "@/modules/organizations/workspaces/use-appoint-owner";
import { useEmergencyAccessHistory } from "@/modules/organizations/workspaces/use-emergency-access";
import { allWorkspacesOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const AppointOwnerDialog = lazy(async () => import("./-AppointOwnerDialog"));

export const Route = createFileRoute("/_authenticated/admin/workspaces")({
	head: organizationAdminHead(PAGE_LABELS["instance-workspaces"]),
	validateSearch: z.object({ q: z.string().max(200).optional().catch(undefined) }),
	component: AdminWorkspacesPage,
});

function AdminWorkspacesPage() {
	const navigate = useNavigate({ from: Route.fullPath });
	const search = Route.useSearch().q ?? "";
	const deferredSearch = useDeferredValue(search);

	const listOptions = allWorkspacesOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const list = retainedRead(listQuery);
	const all: AdminWorkspaceView[] = list.data ?? [];

	const [team, setTeam] = useState<number>();
	const selected = all.find((w) => w.id === team)?.id;
	const history = useEmergencyAccessHistory(selected);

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

	const confirmAccess = useRecentSignIn(appoint.challenge !== undefined);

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
					history={history}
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
				{...confirmAccess}
			/>
		</PageLayout>
	);
}
