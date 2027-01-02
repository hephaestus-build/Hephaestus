import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import type { UsageView } from "@/modules/ai/budgets/WorkspaceLlmUsagePage";

export function useWorkspaceUsage(workspaceSlug: string, month: string) {
	const reportQuery = useQuery({
		...getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month } }),
		placeholderData: keepPreviousData,
	});
	const report = reportQuery.data;
	const view: UsageView = panelState(reportQuery, (data) => ({
		status: "ready" as const,
		report: data,
	}));

	return { report, view };
}
