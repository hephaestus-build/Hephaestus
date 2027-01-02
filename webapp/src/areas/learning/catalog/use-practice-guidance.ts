import { useQuery } from "@tanstack/react-query";

import { getPracticeGuidanceOptions } from "@/api/@tanstack/react-query.gen";
import type { PracticeGuidanceDto } from "@/api/types.gen";
import { type PanelState, panelState } from "@/lib/panel-state";

/**
 * The guidance of a practice, loading while none is chosen. It keeps the app's staleTime: the server
 * answers a refetch of an unchanged guidance with a 304.
 */
export function usePracticeGuidance(
	workspaceSlug: string,
	practiceSlug?: string,
): PanelState<PracticeGuidanceDto> {
	const query = useQuery({
		...getPracticeGuidanceOptions({
			path: { workspaceSlug, practiceSlug: practiceSlug ?? "" },
		}),
		enabled: practiceSlug !== undefined,
	});
	return panelState(query, (data) => ({ status: "ready" as const, ...data }));
}
