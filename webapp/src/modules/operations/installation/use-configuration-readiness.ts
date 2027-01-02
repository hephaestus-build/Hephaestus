import { useQuery } from "@tanstack/react-query";
import { adminGetConfigurationReadinessOptions } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function configurationReadinessOptions() {
	return adminGetConfigurationReadinessOptions();
}

export function useConfigurationReadiness() {
	const readinessOptions = configurationReadinessOptions();
	const readinessQuery = useQuery(readinessOptions);
	useQueryReadRefusal(readinessOptions.queryKey, readinessQuery.isError, readinessQuery.error);

	return readinessQuery;
}
