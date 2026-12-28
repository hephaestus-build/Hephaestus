import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	createFileRoute,
	Link,
	linkOptions,
	retainSearchParams,
	useLocation,
} from "@tanstack/react-router";
import { useRef, useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	adminGetLlmUsageReportOptions,
	adminGetLlmUsageReportQueryKey,
	adminUpdateWorkspaceLlmBudgetMutation,
	adminGetInstanceOverviewQueryKey,
	adminGetWorkspaceHealthQueryKey,
	adminListWorkspacesOptions,
	getLlmUsageReportQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { AdminInstanceLlmUsageTable } from "@/areas/ai-models/admin/usage/AdminInstanceLlmUsageTable";
import { AdminSetBudgetDialog } from "@/areas/ai-models/admin/usage/AdminSetBudgetDialog";
import { InstallationSpend } from "@/areas/ai-models/admin/usage/InstallationSpend";
import { MonthNavigator } from "@/areas/ai-models/admin/usage/MonthNavigator";
import {
	type AdminInstanceUsageView,
	instanceUsageSearchSchema,
	monthOf,
	USAGE_SEARCH_PARAMS,
} from "@/areas/ai-models/admin/usage/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { instanceAdminHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

import { NewWorkspaceBudgetSection } from "./-NewWorkspaceBudgetSection";

const DEFAULT_VIEW: AdminInstanceUsageView = { q: "", sort: "sharedSpend", desc: true, page: 0 };

export const Route = createFileRoute("/_authenticated/admin/settings/usage")({
	head: instanceAdminHead(PAGE_LABELS["instance-ai-usage"]),
	component: AdminInstanceUsagePage,
	validateSearch: instanceUsageSearchSchema,
	search: { middlewares: [retainSearchParams(USAGE_SEARCH_PARAMS)] },
});

function AdminInstanceUsagePage() {
	const queryClient = useQueryClient();
	const search = Route.useSearch();
	const month = monthOf(search);
	const setSearch = useSearchState();
	const view: AdminInstanceUsageView = {
		q: search.q ?? DEFAULT_VIEW.q,
		sort: search.sort ?? DEFAULT_VIEW.sort,
		desc: search.desc ?? DEFAULT_VIEW.desc,
		page: search.page ?? DEFAULT_VIEW.page,
	};
	const [editing, setEditing] = useState<AdminWorkspaceLlmUsage | null>(null);
	const onScreenWorkspaceRef = useRef<AdminWorkspaceLlmUsage | null>(null);
	const editBudgetFor = (workspace: AdminWorkspaceLlmUsage | null) => {
		onScreenWorkspaceRef.current = workspace;
		setEditing(workspace);
	};
	const returnTo = useLocation({ select: (location) => location.href });
	const workspaces = useQuery(adminListWorkspacesOptions());
	const ids = new Map(
		(workspaces.isError ? [] : (workspaces.data ?? [])).map((workspace) => [
			workspace.workspaceSlug,
			workspace.id,
		]),
	);

	const listQuery = useQuery(adminGetLlmUsageReportOptions({ query: { month } }));
	const fx = listQuery.data?.fx;

	const updateBudget = useMutation({
		...adminUpdateWorkspaceLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() });
			void queryClient.invalidateQueries({ queryKey: adminGetInstanceOverviewQueryKey() });
			void queryClient.invalidateQueries({ queryKey: adminGetWorkspaceHealthQueryKey() });
			void queryClient.invalidateQueries({
				queryKey: getLlmUsageReportQueryKey({
					path: { workspaceSlug: variables.path.workspaceSlug },
				}),
			});
			toast.success(
				variables.body.unlimited === true
					? "No limit saved. New calls resume within a minute."
					: "Budget saved. New calls resume within a minute.",
			);
			editBudgetFor(null);
		},
		onError: (error, variables) => {
			if (onScreenWorkspaceRef.current?.workspaceSlug !== variables.path.workspaceSlug) {
				toast.error("We could not save the budget", { description: problemDetailOf(error) });
			}
		},
	});

	const canGoNext = canStepForwardFrom(month);
	const isCurrentMonth = isCurrentMonthUtc(month);

	const handleSubmitBudget = (monthlyBudgetUsd: number | null) => {
		if (!editing) {
			return;
		}
		updateBudget.mutate({
			path: { workspaceSlug: editing.workspaceSlug },
			body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
		});
	};

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-ai-usage"]}
				description="You set each workspace’s budget for shared models. Workspace admins set the cap for their own provider."
				actions={
					<MonthNavigator
						month={month}
						canGoNext={canGoNext}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								from={Route.fullPath}
								to="/admin/settings/usage"
								search={(previous) => ({ ...previous, month: nextMonth })}
								resetScroll={false}
							/>
						)}
					/>
				}
			/>

			<AdminInstanceLlmUsageTable
				month={month}
				asOf={listQuery.dataUpdatedAt}
				usage={panelState(listQuery, (data) => ({
					status: "ready" as const,
					rows: data.workspaces,
				}))}
				fx={fx}
				isCurrentMonth={isCurrentMonth}
				view={view}
				onViewChange={(patch) => {
					void setSearch(
						(previous) => {
							const next = { ...view, ...patch };
							return {
								...previous,
								q: next.q === "" ? undefined : next.q,
								sort: next.sort === DEFAULT_VIEW.sort ? undefined : next.sort,
								desc: next.desc === DEFAULT_VIEW.desc ? undefined : next.desc,
								page: next.page === 0 ? undefined : next.page,
							};
						},
						{ replace: true },
					);
				}}
				workspaceLink={(slug) => {
					const id = ids.get(slug);
					return id === undefined
						? undefined
						: linkOptions({
								to: "/admin/workspaces/$workspaceId",
								params: { workspaceId: String(id) },
								search: { month, returnTo },
								hash: "usage-details",
							});
				}}
				onEditSharedModelBudget={editBudgetFor}
			/>

			{listQuery.isSuccess && (
				<InstallationSpend usage={listQuery.data.installation} isCurrentMonth={isCurrentMonth} />
			)}
			<NewWorkspaceBudgetSection />

			<AdminSetBudgetDialog
				workspace={editing}
				fx={fx}
				isCurrentMonth={isCurrentMonth}
				pending={updateBudget.isPending}
				serverError={
					updateBudget.error == null
						? null
						: problemDetailOf(updateBudget.error, "We could not save the budget")
				}
				onOpenChange={(open) => {
					if (!open) {
						editBudgetFor(null);
						updateBudget.reset();
					}
				}}
				onSubmit={handleSubmitBudget}
			/>
		</PageLayout>
	);
}
