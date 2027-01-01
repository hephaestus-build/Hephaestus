import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import type { UsageView } from "@/areas/ai/usage/admin/WorkspaceLlmUsagePage";
import { panelState } from "@/lib/panel-state";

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
