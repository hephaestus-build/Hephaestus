import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";

import { practiceGroups, workspacePractices } from "./fixtures";
import { groupFacetOptions, type PracticeFacetOption, practiceFacetOptions } from "./ResultFilters";

/** The options of the shared scope's facets, loaded, for the stories of every review list. */
export const STORY_GROUPS: FacetSource = {
	options: groupFacetOptions(practiceGroups),
	status: "success",
};

export const STORY_PRACTICES: FacetSource<PracticeFacetOption> = {
	options: practiceFacetOptions(workspacePractices, practiceGroups),
	status: "success",
};
