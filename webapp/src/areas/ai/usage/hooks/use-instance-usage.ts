import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { adminGetLlmUsageReportOptions } from "@/api/@tanstack/react-query.gen";
import { queryLoadState } from "@/lib/panel-state";

export function useInstanceUsage(month: string) {
	const listQuery = useQuery({
		...adminGetLlmUsageReportOptions({ query: { month } }),
		placeholderData: keepPreviousData,
	});
	return {
		fx: listQuery.data?.fx,
		currentReport: !listQuery.isPlaceholderData && !listQuery.isError ? listQuery.data : undefined,
		report: queryLoadState(listQuery),
	};
}
