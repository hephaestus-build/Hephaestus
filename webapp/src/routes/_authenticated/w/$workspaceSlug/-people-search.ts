import { z } from "zod";
import { ACTIVITY_CATEGORIES } from "@/areas/work/activity/activity-kind-defs";
import { ACTIVITY_PRESETS } from "@/areas/work/activity/activity-period";
import {
	activityPeriodSearchSchema,
	activityWeekSearch,
	SELF_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import { memberFilters } from "@/areas/workspaces/admin/members/member-filters";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { multiValue } from "@/lib/search-params";

export const directorySearch = activityPeriodSearchSchema.extend({
	range: z.enum(ACTIVITY_PRESETS).optional().catch(undefined),
	q: z
		.union([z.string().max(200), z.number().transform(String)])
		.optional()
		.catch(undefined),
	team: z.coerce
		.string()
		.regex(/^(?:[1-9][0-9]*|none)$/u)
		.optional()
		.catch(undefined),
	teamSearch: z.string().max(200).optional().catch(undefined),
	all: z.boolean().optional().catch(undefined),
	page: z.coerce.number().int().min(0).optional().catch(undefined),
	size: z.coerce.number().int().min(10).max(50).optional().catch(undefined),
});

export const personSearch = activityPeriodSearchSchema.extend({
	...detailStackSchema(SELF_ACTIVITY_LEVEL_KINDS).shape,
	team: z.coerce.string().min(1).optional().catch(undefined),
	week: activityWeekSearch,
	repo: multiValue,
	returnTo: z.string().max(2048).optional().catch(undefined),
	category: z
		.enum(["all", ...ACTIVITY_CATEGORIES])
		.default("all")
		.catch("all"),
});
export const teamSearch = activityPeriodSearchSchema.extend({ week: activityWeekSearch });

export const manageSearch = directorySearch.extend({
	choice: z.enum(memberFilters).optional().catch(undefined),
	grouped: z.boolean().optional().catch(undefined),
	tree: z.boolean().optional().catch(undefined),
	former: z.boolean().optional().catch(undefined),
	hidden: z.boolean().optional().catch(undefined),
	sort: z.enum(["name", "username"]).optional().catch(undefined),
	desc: z.boolean().optional().catch(undefined),
	back: directorySearch.optional().catch(undefined),
});
export type ManageSearch = z.infer<typeof manageSearch>;
