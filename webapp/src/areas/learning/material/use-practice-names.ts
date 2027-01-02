import { useQuery } from "@tanstack/react-query";

import { listPracticesOptions } from "@/api/@tanstack/react-query.gen";

/** Every practice of the workspace by name, as Practice setup lists them. Only an admin can read it. */
export function usePracticeNames(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	const query = useQuery({ ...listPracticesOptions({ path: { workspaceSlug } }), enabled });
	return {
		practices: (query.data ?? []).map(({ slug, currentVersion }) => ({
			slug,
			name: currentVersion.name ?? slug,
		})),
		failed: query.isError,
		loading: query.isLoading,
	};
}
