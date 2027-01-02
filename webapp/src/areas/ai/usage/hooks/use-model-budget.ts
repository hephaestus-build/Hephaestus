import { useQuery } from "@tanstack/react-query";
import { getLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import { currentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";

/** A failed budget read does not block model selection. */
export function useModelBudget(workspaceSlug: string) {
	const usageQuery = useQuery({
		...getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month: currentMonthUtc() } }),
		staleTime: 60_000,
	});
	return usageQuery.data;
}
