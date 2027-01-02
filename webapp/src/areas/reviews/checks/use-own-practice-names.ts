import { useQuery } from "@tanstack/react-query";

import { getOwnPracticeStandingsOptions } from "@/api/@tanstack/react-query.gen";

/** The practices that the person's own page shows, by name. */
export function useOwnPracticeNames(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	const query = useQuery({
		...getOwnPracticeStandingsOptions({ path: { workspaceSlug } }),
		enabled,
	});
	return {
		practices: (query.data ?? []).map(({ slug, name }) => ({ slug, name })),
		failed: query.isError,
		loading: query.isLoading,
	};
}
