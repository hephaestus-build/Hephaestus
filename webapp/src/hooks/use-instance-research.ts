import { useQuery } from "@tanstack/react-query";

import { adminHasResearchOptions } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useInstanceResearch(isInstanceAdmin: boolean) {
	const options = adminHasResearchOptions();
	const query = useQuery({ ...options, enabled: isInstanceAdmin, staleTime: 60_000 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return isInstanceAdmin && !query.isError && query.data === true;
}
