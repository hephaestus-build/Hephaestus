import { useQuery } from "@tanstack/react-query";

import { getItemFactsOptions } from "@/api/@tanstack/react-query.gen";

/** What a review can read about one piece of work. */
export function useItemFacts(workspaceSlug: string, itemId: string) {
	return useQuery({
		...getItemFactsOptions({ path: { workspaceSlug, itemId } }),
		// An item outside the monitored repositories has no facts: asking again answers the same.
		retry: false,
	});
}
