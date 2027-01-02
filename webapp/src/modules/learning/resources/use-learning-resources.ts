import { useQuery } from "@tanstack/react-query";

import { listLearningResourcesOptions } from "@/api/@tanstack/react-query.gen";
import type { LearningResource } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";

export function useLearningResources(workspaceSlug: string) {
	const read = useQuery(listLearningResourcesOptions({ path: { workspaceSlug } }));
	return panelState(read, (resources) => ({ status: "ready" as const, resources }));
}

function onlyPractices(resources: readonly LearningResource[]) {
	return resources.filter(({ type }) => type === "PRACTICE");
}

/** The practices among the resources, for a list that leads to each of them. */
export function usePracticesInUse(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	return useQuery({
		...listLearningResourcesOptions({ path: { workspaceSlug } }),
		enabled,
		select: onlyPractices,
	});
}
