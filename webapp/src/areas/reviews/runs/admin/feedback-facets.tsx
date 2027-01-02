import { WITHHOLDING_FAMILY_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import { listFacet } from "@/components/patterns/results/AppliedFacetPills";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { definitionFor, statusFacetOptions } from "@/components/patterns/status/status-def";
import { DELIVERY_STATE_DEFS } from "@/domain/feedback/delivery-state-defs";
import { REVIEW_FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { FEEDBACK_LOCATION_DEFS } from "@/domain/feedback/feedback-location-defs";
import { nonEmpty } from "@/lib/search-params";

import type { FeedbackFilter } from "./feedback-filter";

const STATE_OPTIONS = statusFacetOptions(DELIVERY_STATE_DEFS);
const DESTINATION_OPTIONS = statusFacetOptions(REVIEW_FEEDBACK_DESTINATION_DEFS);
const WITHHELD_FAMILY_OPTIONS = statusFacetOptions(WITHHOLDING_FAMILY_DEFS);

/** The filters that only feedback has, for the filter bar of the page that lists it. */
export function feedbackFacets(
	filter: FeedbackFilter,
	/** Reports one changed filter. */
	onPatch: (patch: Partial<FeedbackFilter>) => void,
) {
	const state = listFacet("Delivery", STATE_OPTIONS, filter.state, (values) =>
		onPatch({ state: nonEmpty(values) }),
	);
	const destination = listFacet("Destination", DESTINATION_OPTIONS, filter.destination, (values) =>
		onPatch({ destination: nonEmpty(values) }),
	);
	const withheld = listFacet(
		"Why withheld",
		WITHHELD_FAMILY_OPTIONS,
		filter.withheldFamily,
		(values) => onPatch({ withheldFamily: nonEmpty(values) }),
	);
	return {
		facets: (
			<>
				{state.control}
				{destination.control}
				{withheld.control}
			</>
		),
		pills: [...state.pills, ...destination.pills, ...withheld.pills],
		referencePills: (
			<>
				{filter.location !== undefined && (
					<ReferenceFilterPill
						label="Where"
						value={definitionFor(FEEDBACK_LOCATION_DEFS, filter.location).label}
						onClear={() => onPatch({ location: undefined })}
					/>
				)}
				{filter.withdrawn !== undefined && (
					<ReferenceFilterPill
						label="Withdrawn"
						value={filter.withdrawn ? "Only" : "Excluded"}
						onClear={() => onPatch({ withdrawn: undefined })}
					/>
				)}
				{filter.partlyDelivered !== undefined && (
					<ReferenceFilterPill
						label="Partly delivered"
						value={filter.partlyDelivered ? "Only" : "Excluded"}
						onClear={() => onPatch({ partlyDelivered: undefined })}
					/>
				)}
			</>
		),
	};
}
