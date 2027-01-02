import { useQuery } from "@tanstack/react-query";
import { listGlobalContributorsOptions } from "@/api/@tanstack/react-query.gen";

export function useContributors() {
	return useQuery({
		...listGlobalContributorsOptions(),
		gcTime: Number.POSITIVE_INFINITY,
	});
}
