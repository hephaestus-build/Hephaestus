import { useQuery } from "@tanstack/react-query";
import { adminGetServerOperationsOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useServerOperationsQuery(enabled = true) {
	const options = adminGetServerOperationsOptions();
	const query = useQuery({ ...options, enabled, refetchInterval: 60_000 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return query;
}

export function useServerOperations(enabled = true) {
	return panelState(useServerOperationsQuery(enabled), (operations) => ({
		status: "ready" as const,
		operations,
	}));
}
