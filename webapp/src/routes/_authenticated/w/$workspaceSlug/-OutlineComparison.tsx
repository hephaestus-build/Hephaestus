import { useQuery } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { getOutlineComparisonOptions } from "@/api/@tanstack/react-query.gen";
import { type ComparisonProps, WorkComparison } from "@/integrations/items/WorkComparison";
import { panelState, readRetry } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

function OutlineComparison({ workspaceSlug, itemId, from, to, children }: ComparisonProps) {
	const options = getOutlineComparisonOptions({
		path: { workspaceSlug, itemId },
		query: { from, to },
	});
	const result = useQuery({
		...options,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchOnWindowFocus: false,
	});
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	if (!result.isFetchedAfterMount) {
		return children({ status: "loading" });
	}
	if (result.isError && problemStatusOf(result.error) === 404) {
		return children({ status: "unavailable", ...readRetry(result) });
	}
	return children(panelState(result, (data) => ({ status: "ready" as const, ...data })));
}

export function OutlineComparisonProvider({ children }: { children: ReactNode }) {
	return <WorkComparison value={OutlineComparison}>{children}</WorkComparison>;
}
