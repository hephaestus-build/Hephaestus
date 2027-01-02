import { useQuery } from "@tanstack/react-query";

import { listLearningActivitiesOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

export function useLearningActivities(workspaceSlug: string) {
	const read = useQuery(listLearningActivitiesOptions({ path: { workspaceSlug } }));
	return panelState(read, (activities) => ({ status: "ready" as const, activities }));
}
