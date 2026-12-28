import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";

import {
	adminGetInstanceOverviewQueryKey,
	adminGetWorkspaceDetailsOptions,
	adminGetWorkspaceUsageOptions,
	adminGetWorkspaceHealthQueryKey,
	adminGetLlmUsageReportQueryKey,
	adminUpdateWorkspaceLlmBudgetMutation,
	listWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceDetails, AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { AdminSetBudgetDialog } from "@/areas/ai-models/admin/usage/AdminSetBudgetDialog";
import { AdminWorkspaceBudget } from "@/areas/ai-models/admin/usage/AdminWorkspaceBudget";
import { AdminWorkspaceUsageDetails } from "@/areas/ai-models/admin/usage/AdminWorkspaceUsageDetails";
import { MonthNavigator } from "@/areas/ai-models/admin/usage/MonthNavigator";
import { monthOf, usageSearchSchema } from "@/areas/ai-models/admin/usage/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import { workspaceAuditSearchSchema } from "@/areas/operations/admin/audit/audit-search";
import { ConfigAuditPanel } from "@/areas/operations/admin/audit/ConfigAuditPanel";
import { ServerNow } from "@/areas/operations/admin/instance/ServerNow";
import { useAdminConfigAuditRead } from "@/areas/operations/hooks/use-config-audit-read";
import { AdminWorkspacePage } from "@/areas/workspaces/admin/workspaces/AdminWorkspacePage";
import { canAppointWorkspaceOwner } from "@/areas/workspaces/admin/workspaces/AdminWorkspacesTable";
import { AppointOwnerDialog } from "@/areas/workspaces/admin/workspaces/AppointOwnerDialog";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useNow } from "@/hooks/use-now";
import { instanceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useAppointOwner } from "./-use-appoint-owner";
import { useServerOperations } from "./-use-server-operations";

export const Route = createFileRoute("/_authenticated/admin/workspaces/$workspaceId")({
	validateSearch: workspaceAuditSearchSchema.extend(usageSearchSchema.shape).extend({
		returnTo: z.string().max(2048).optional().catch(undefined),
	}),
	beforeLoad: ({ params }) => {
		const id = Number(params.workspaceId);
		if (!/^[1-9]\d*$/u.test(params.workspaceId) || !Number.isSafeInteger(id)) {
			throw notFound();
		}
		return { id };
	},
	head: instanceAdminHead("Workspace"),
	component: AdminWorkspaceRoute,
});

function AdminWorkspaceRoute() {
	const { id } = Route.useRouteContext();
	const options = adminGetWorkspaceDetailsOptions({ path: { workspaceId: id } });
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state = panelState(query, (details) => ({ status: "ready" as const, details }));
	return <AdminWorkspaceContents key={id} state={state} />;
}

function AdminWorkspaceContents({
	state,
}: {
	state: Parameters<typeof AdminWorkspacePage>[0]["state"];
}) {
	const queryClient = useQueryClient();
	const { id } = Route.useRouteContext();
	const operations = useServerOperations(state.status === "ready");
	const myWorkspaces = useQuery({ ...listWorkspacesOptions(), enabled: state.status === "ready" });
	const canHandOver =
		myWorkspaces.isSuccess &&
		myWorkspaces.data.some(
			(workspace) => workspace.id === id && workspace.status === "ACTIVE" && workspace.onlyOwner,
		);
	const detailsKey = adminGetWorkspaceDetailsOptions({ path: { workspaceId: id } }).queryKey;
	const appoint = useAppointOwner(() => {
		void queryClient.invalidateQueries({ queryKey: detailsKey });
	});
	const [editing, setEditing] = useState<AdminWorkspaceLlmUsage | null>(null);
	const update = useMutation({
		...adminUpdateWorkspaceLlmBudgetMutation(),
		onSuccess: async () => {
			setEditing(null);
			toast.success("Budget saved");
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: detailsKey }),
				queryClient.invalidateQueries({
					queryKey: adminGetWorkspaceUsageOptions({ path: { workspaceId: id } }).queryKey,
				}),
				queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() }),
				queryClient.invalidateQueries({ queryKey: adminGetInstanceOverviewQueryKey() }),
				queryClient.invalidateQueries({ queryKey: adminGetWorkspaceHealthQueryKey() }),
			]);
		},
	});
	const openBudget = ({ usage }: AdminWorkspaceDetails) => {
		update.reset();
		setEditing(usage);
	};
	return (
		<>
			<AdminWorkspacePage
				now={<ServerNow state={operations} workspaceId={id} />}
				inboxes={
					operations.status === "ready"
						? operations.operations.inboxes.filter((i) => i.workspaceId === id)
						: undefined
				}
				lastFeedbackAt={
					operations.status === "ready"
						? operations.operations.workspaces.find((w) => w.workspaceId === id)?.lastFeedbackAt
						: undefined
				}
				state={state}
				canHandOver={canHandOver}
				onChangeBudget={openBudget}
				onAppointOwner={
					state.status === "ready" && canAppointWorkspaceOwner(state.details.workspace)
						? () => appoint.open(state.details.workspace)
						: undefined
				}
				budget={state.status === "ready" && <AdminWorkspaceBudget details={state.details} />}
				usageDetails={state.status === "ready" && <WorkspaceUsage details={state.details} />}
				audit={
					state.status === "ready" && <WorkspaceAudit workspaceId={state.details.workspace.id} />
				}
			/>
			{state.status === "ready" && <AppointOwnerDialog {...appoint.dialog} />}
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

			<AdminSetBudgetDialog
				workspace={state.status === "ready" ? editing : null}
				isCurrentMonth
				pending={update.isPending}
				serverError={
					update.isError
						? problemDetailOf(update.error, "We could not save the budget. Try again.")
						: undefined
				}
				onOpenChange={(open) => {
					if (!open) {
						setEditing(null);
					}
				}}
				onSubmit={(monthlyBudgetUsd) => {
					if (editing === null) {
						return;
					}
					update.mutate({
						path: { workspaceSlug: editing.workspaceSlug },
						body: monthlyBudgetUsd === null ? { unlimited: true } : { monthlyBudgetUsd },
					});
				}}
			/>
		</>
	);
}

function WorkspaceAudit({ workspaceId }: { workspaceId: number }) {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const audit = useAdminConfigAuditRead(search, workspaceId);
	return (
		<ConfigAuditPanel
			recent
			search={search}
			onSearchChange={(patch) => {
				void setSearch((previous) => ({ ...previous, ...patch }));
			}}
			{...audit}
		/>
	);
}

function WorkspaceUsage({ details }: { details: AdminWorkspaceDetails }) {
	const month = monthOf(Route.useSearch());
	const now = new Date(useNow());
	const options = adminGetWorkspaceUsageOptions({
		path: { workspaceId: details.workspace.id },
		query: { month },
	});
	const usage = useQuery(options);
	useQueryReadRefusal(options.queryKey, usage.isError, usage.error);
	return (
		<div id="usage-details">
			<AdminWorkspaceUsageDetails
				workspace={details.usage}
				detail={panelState(usage, (report) => ({ status: "ready", report }))}
				fx={usage.data?.fx}
				month={month}
				now={now}
				isCurrentMonth={isCurrentMonthUtc(month)}
				monthControl={
					<MonthNavigator
						month={month}
						canGoNext={canStepForwardFrom(month)}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								from={Route.fullPath}
								to="."
								search={(previous) => ({ ...previous, month: nextMonth })}
								hash="usage-details"
								resetScroll={false}
								replace
							/>
						)}
					/>
				}
			/>
		</div>
	);
}
