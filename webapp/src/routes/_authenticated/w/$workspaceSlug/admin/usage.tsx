import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { useWorkspaceBudget } from "@/areas/ai/budgets/hooks/use-workspace-budget";
import {
	monthOf,
	USAGE_SEARCH_PARAMS,
	usageSearchSchema,
} from "@/areas/ai/usage/admin/usage-search";
import { canStepForwardFrom, isCurrentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import { WorkspaceLlmUsagePage } from "@/areas/ai/usage/admin/WorkspaceLlmUsagePage";
import { WorkspaceSetOwnProviderBudgetDialog } from "@/areas/ai/usage/admin/WorkspaceSetOwnProviderBudgetDialog";
import { useWorkspaceUsage } from "@/areas/ai/usage/hooks/use-workspace-usage";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useNow } from "@/lib/hooks/use-now";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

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
	const { report, view } = useWorkspaceUsage(workspaceSlug, month);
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
