import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import { useWorkspaceBudget } from "@/areas/ai/budgets/hooks/use-workspace-budget";
import {
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai/usage/admin/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import {
	type UsageView,
	WorkspaceLlmUsagePage,
} from "@/areas/ai/usage/admin/WorkspaceLlmUsagePage";
import { WorkspaceSetOwnProviderBudgetDialog } from "@/areas/ai/usage/admin/WorkspaceSetOwnProviderBudgetDialog";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { workspaceAdminHead } from "@/domain/navigation/page-title";
import { useNow } from "@/lib/hooks/use-now";
import { panelState } from "@/lib/panel-state";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/usage")({
	head: workspaceAdminHead(PAGE_LABELS["workspace-ai-usage"]),
	component: AdminUsageContainer,
	validateSearch: usageSearchSchema,
	search: { middlewares: [retainSearchParams(USAGE_SEARCH_PARAMS)] },
});

function AdminUsageContainer() {
	const { workspaceSlug } = Route.useParams();
	const month = monthOf(Route.useSearch());
	const { onEditOwnProviderCap, dialog } = useWorkspaceBudget(workspaceSlug);
	const reportQuery = useQuery({
		...getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month } }),
		placeholderData: keepPreviousData,
	});
	const report = reportQuery.data;
	const view: UsageView = panelState(reportQuery, (data) => ({
		status: "ready" as const,
		report: data,
	}));

	const isCurrentMonth = isCurrentMonthUtc(month);
	const canGoNext = canStepForwardFrom(month);
	const now = new Date(useNow());

	return (
		<>
			<WorkspaceLlmUsagePage
				month={month}
				now={now}
				isCurrentMonth={isCurrentMonth}
				canGoNext={canGoNext}
				workspaceSlug={workspaceSlug}
				view={view}
				onEditOwnProviderCap={onEditOwnProviderCap}
			/>
			<WorkspaceSetOwnProviderBudgetDialog
				{...dialog}
				currentCapUsd={report?.ownProviderMonthlyBudgetUsd ?? null}
				currentChoice={report?.ownProviderBudgetChoice ?? "NOT_CHOSEN"}
				fx={report?.fx}
				isCurrentMonth={isCurrentMonth}
			/>
		</>
	);
}
