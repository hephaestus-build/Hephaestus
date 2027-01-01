import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { useRef, useState } from "react";
import { z } from "zod";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	adminClearInstallationLlmBudgetMutation,
	adminUpdateInstallationLlmBudgetMutation,
	getPersonalAiReadinessQueryKey,
	adminGetLlmUsageReportOptions,
	adminGetLlmUsageReportQueryKey,
	adminUpdateWorkspaceLlmBudgetMutation,
	getLlmUsageReportOptions,
	getLlmUsageReportQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { AdminInstanceLlmUsageTable } from "@/areas/ai/usage/admin/AdminInstanceLlmUsageTable";
import { AdminSetBudgetDialog } from "@/areas/ai/usage/admin/AdminSetBudgetDialog";
import { InstallationBudget } from "@/areas/ai/usage/admin/InstallationBudget";
import { MonthNavigator } from "@/areas/ai/usage/admin/MonthNavigator";
import {
	type AdminInstanceUsageView,
	INSTANCE_USAGE_SEARCH_MAX_LENGTH,
	INSTANCE_USAGE_SORTS,
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai/usage/admin/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { instanceAdminHead } from "@/domain/navigation/page-title";
import { useNow } from "@/lib/hooks/use-now";
import { problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

const instanceUsageSearchSchema = usageSearchSchema.extend({
	q: z.string().max(INSTANCE_USAGE_SEARCH_MAX_LENGTH).optional().catch(undefined),
	sort: z.enum(INSTANCE_USAGE_SORTS).optional().catch(undefined),
	desc: z
		.union([z.boolean(), z.enum(["true", "false"]).transform((value) => value === "true")])
		.optional()
		.catch(undefined),
	page: z.coerce.number().int().min(0).optional().catch(undefined),
});

const DEFAULT_VIEW: AdminInstanceUsageView = { q: "", sort: "sharedSpend", desc: true, page: 0 };

export const Route = createFileRoute("/_authenticated/admin/usage")({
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
	const [expanded, setExpanded] = useState<AdminWorkspaceLlmUsage | null>(null);

	const listQuery = useQuery({
		...adminGetLlmUsageReportOptions({ query: { month } }),
		placeholderData: keepPreviousData,
	});
	const fx = listQuery.data?.fx;
	const detailQuery = useQuery({
		...getLlmUsageReportOptions({
			path: { workspaceSlug: expanded?.workspaceSlug ?? "" },
			query: { month },
		}),
		enabled: expanded != null,
	});

	const updateBudget = useMutation({
		...adminUpdateWorkspaceLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() });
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

	const [editingInstallation, setEditingInstallation] = useState(false);
	const installationSaved = async () => {
		setEditingInstallation(false);
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() }),
			queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey() }),
		]);
		toast.success("Installation budget updated");
	};
	const setInstallation = useMutation({
		...adminUpdateInstallationLlmBudgetMutation(),
		onSuccess: installationSaved,
	});
	const clearInstallation = useMutation({
		...adminClearInstallationLlmBudgetMutation(),
		onSuccess: installationSaved,
		onError: (error) =>
			toast.error("We could not clear the budget", { description: problemDetailOf(error) }),
	});

	const canGoNext = canStepForwardFrom(month);
	const isCurrentMonth = isCurrentMonthUtc(month);
	const now = new Date(useNow());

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
				description="Review model usage and workspace budgets for this instance."
				actions={
					<MonthNavigator
						month={month}
						canGoNext={canGoNext}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								from={Route.fullPath}
								to="/admin/usage"
								search={(previous) => ({ ...previous, month: nextMonth })}
								resetScroll={false}
							/>
						)}
					/>
				}
			/>

			{listQuery.data && !listQuery.isPlaceholderData && !listQuery.isError && (
				<InstallationBudget
					installation={listQuery.data.installation}
					organizations={listQuery.data.organizations}
					fx={fx}
					current={isCurrentMonth}
					editing={editingInstallation}
					pending={setInstallation.isPending || clearInstallation.isPending}
					serverError={
						setInstallation.error
							? problemDetailOf(setInstallation.error, "We could not save the budget")
							: undefined
					}
					onClear={() => clearInstallation.mutate({})}
					onEdit={(open) => {
						setEditingInstallation(open);
						if (!open) {
							setInstallation.reset();
						}
					}}
					onSubmit={(monthlyBudgetUsd) =>
						setInstallation.mutate({
							body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
						})
					}
				/>
			)}
			<AdminInstanceLlmUsageTable
				usage={panelState(listQuery, (data) => ({
					status: "ready" as const,
					rows: data.workspaces,
				}))}
				month={month}
				now={now}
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
				expandedWorkspaceSlug={expanded?.workspaceSlug ?? null}
				detail={panelState(detailQuery, (report) => ({ status: "ready" as const, report }))}
				onToggleDetails={(workspace) =>
					setExpanded((current) =>
						current?.workspaceSlug === workspace.workspaceSlug ? null : workspace,
					)
				}
				onEditSharedModelBudget={editBudgetFor}
			/>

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
