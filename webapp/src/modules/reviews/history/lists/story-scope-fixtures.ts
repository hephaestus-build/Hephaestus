import { workspacePractices } from "@/mocks/fixtures/review-records";

import type { FacetSource } from "@/modules/reviews/history/facet-source";
import {
	practiceFacetOptions,
	type PracticeFacetOption,
} from "@/modules/reviews/history/practice-facet";

/** The practices of the shared scope, loaded, for the stories of every review list. */
export const STORY_PRACTICES: FacetSource<PracticeFacetOption> = {
	options: practiceFacetOptions(workspacePractices),
	status: "success",
};
