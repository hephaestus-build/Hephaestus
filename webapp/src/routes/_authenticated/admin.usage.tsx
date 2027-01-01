import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { z } from "zod";
import { useInstanceBudgets } from "@/areas/ai/budgets/hooks/use-instance-budgets";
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
import { useInstanceUsage } from "@/areas/ai/usage/hooks/use-instance-usage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { instanceAdminHead } from "@/domain/navigation/page-title";
import { useNow } from "@/lib/hooks/use-now";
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
	const search = Route.useSearch();
	const month = monthOf(search);
	const setSearch = useSearchState();
	const view: AdminInstanceUsageView = {
		q: search.q ?? DEFAULT_VIEW.q,
		sort: search.sort ?? DEFAULT_VIEW.sort,
		desc: search.desc ?? DEFAULT_VIEW.desc,
		page: search.page ?? DEFAULT_VIEW.page,
	};
	const { editBudgetFor, workspaceBudget, installationBudget } = useInstanceBudgets();
	const { fx, currentReport, table } = useInstanceUsage(month);
	const canGoNext = canStepForwardFrom(month);
	const isCurrentMonth = isCurrentMonthUtc(month);
	const now = new Date(useNow());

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

			{currentReport && (
				<InstallationBudget
					installation={currentReport.installation}
					organizations={currentReport.organizations}
					fx={fx}
					current={isCurrentMonth}
					{...installationBudget}
				/>
			)}
			<AdminInstanceLlmUsageTable
				{...table}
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
				onEditSharedModelBudget={editBudgetFor}
			/>

			<AdminSetBudgetDialog {...workspaceBudget} fx={fx} isCurrentMonth={isCurrentMonth} />
		</PageLayout>
	);
}
