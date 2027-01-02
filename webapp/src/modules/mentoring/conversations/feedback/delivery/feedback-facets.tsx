import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { toolSource } from "@/domain/integrations/tools";

import type { FeedbackFilter } from "./feedback-filter";

/** The filters that only feedback has. A link sets them, so they show as pills without a control. */
export function feedbackFacets(
	filter: FeedbackFilter,
	/** Reports one changed filter. */
	onPatch: (patch: Partial<FeedbackFilter>) => void,
) {
	return {
		facets: null,
		pills: [],
		referencePills: (
			<>
				{filter.tool !== undefined && (
					<ReferenceFilterPill
						label="Tool"
						value={toolSource(filter.tool).name}
						onClear={() => onPatch({ tool: undefined })}
					/>
				)}
				{filter.withdrawn !== undefined && (
					<ReferenceFilterPill
						label="Withdrawn"
						value={filter.withdrawn ? "Only" : "Excluded"}
						onClear={() => onPatch({ withdrawn: undefined })}
					/>
				)}
			</>
		),
	};
}
