import { useQuery } from "@tanstack/react-query";

import { listLearningResourcesOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

export function useLearningResources(workspaceSlug: string) {
	const read = useQuery(listLearningResourcesOptions({ path: { workspaceSlug } }));
	return panelState(read, (resources) => ({ status: "ready" as const, resources }));
}
