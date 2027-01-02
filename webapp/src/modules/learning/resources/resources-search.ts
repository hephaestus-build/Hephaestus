import { z } from "zod";

export const RESOURCE_TYPES = ["PRACTICE", "GUIDE", "EXAMPLE", "CASE"] as const;

export type ResourceType = (typeof RESOURCE_TYPES)[number];

/** What the address of a list of resources keeps, for members and under Manage. */
export const resourcesSearch = z.object({
	search: z.string().optional().catch(undefined),
	type: z.enum(RESOURCE_TYPES).optional().catch(undefined),
});
