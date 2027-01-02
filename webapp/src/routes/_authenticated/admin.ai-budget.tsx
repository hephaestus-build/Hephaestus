import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { z } from "zod";
import { useOrganizationBudgets } from "@/areas/ai/budgets/hooks/use-organization-budgets";
import { AdminSetBudgetDialog } from "@/areas/ai/usage/admin/AdminSetBudgetDialog";
import { MonthNavigator } from "@/areas/ai/usage/admin/MonthNavigator";
import { OrganizationBudget } from "@/areas/ai/usage/admin/OrganizationBudget";
import { OrganizationUsageTable } from "@/areas/ai/usage/admin/OrganizationUsageTable";
import {
	type OrganizationUsageView,
	ORGANIZATION_USAGE_SEARCH_MAX_LENGTH,
	ORGANIZATION_USAGE_SORTS,
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai/usage/admin/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import { useOrganizationUsage } from "@/areas/ai/usage/hooks/use-organization-usage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useNow } from "@/lib/hooks/use-now";
import { useSearchState } from "@/lib/search-params";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

const budgetSearchSchema = usageSearchSchema.extend({
	q: z.string().max(ORGANIZATION_USAGE_SEARCH_MAX_LENGTH).optional().catch(undefined),
	sort: z.enum(ORGANIZATION_USAGE_SORTS).optional().catch(undefined),
	desc: z
		.union([z.boolean(), z.enum(["true", "false"]).transform((value) => value === "true")])
		.optional()
		.catch(undefined),
	page: z.coerce.number().int().min(0).optional().catch(undefined),
});

const DEFAULT_VIEW: OrganizationUsageView = { q: "", sort: "sharedSpend", desc: true, page: 0 };

export const Route = createFileRoute("/_authenticated/admin/ai-budget")({
	head: organizationAdminHead(PAGE_LABELS["organization-ai-budget"]),
	component: OrganizationAiBudgetPage,
	validateSearch: budgetSearchSchema,
	search: { middlewares: [retainSearchParams(USAGE_SEARCH_PARAMS)] },
});

function OrganizationAiBudgetPage() {
	const search = Route.useSearch();
	const month = monthOf(search);
	const setSearch = useSearchState();
	const view: OrganizationUsageView = {
		q: search.q ?? DEFAULT_VIEW.q,
		sort: search.sort ?? DEFAULT_VIEW.sort,
		desc: search.desc ?? DEFAULT_VIEW.desc,
		page: search.page ?? DEFAULT_VIEW.page,
	};
	const { editBudgetFor, workspaceBudget, organizationBudget } = useOrganizationBudgets();
	const { fx, table } = useOrganizationUsage(month);

	const canGoNext = canStepForwardFrom(month);
	const isCurrentMonth = isCurrentMonthUtc(month);
	const now = new Date(useNow());

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["organization-ai-budget"]}
				description="Review AI costs and choose the budgets of your organization."
				actions={
					<MonthNavigator
						month={month}
						canGoNext={canGoNext}
						renderMonthLink={(nextMonth, props) => (
							<Link
								{...props}
								from={Route.fullPath}
								to="/admin/ai-budget"
								search={(previous) => ({ ...previous, month: nextMonth })}
								resetScroll={false}
							/>
						)}
					/>
				}
			/>

			{isCurrentMonth && <OrganizationBudget {...organizationBudget} fx={fx} />}
			<OrganizationUsageTable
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
