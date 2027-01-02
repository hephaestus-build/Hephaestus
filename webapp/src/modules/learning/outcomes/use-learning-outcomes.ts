import { useQuery } from "@tanstack/react-query";

import { listLearningOutcomesOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

export function useLearningOutcomes(workspaceSlug: string) {
	const read = useQuery(listLearningOutcomesOptions({ path: { workspaceSlug } }));
	return panelState(read, (outcomes) => ({ status: "ready" as const, outcomes }));
}
