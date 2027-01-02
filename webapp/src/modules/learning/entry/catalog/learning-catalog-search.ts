import { z } from "zod";
import type { LearningType } from "@/api/types.gen";

/** Every type of entry, from what people learn to what helps them. */
export const LEARNING_TYPES = [
	"COMPETENCY",
	"LEARNING_OUTCOME",
	"ACTIVITY",
	"PRACTICE",
	"GUIDE",
	"EXAMPLE",
	"CASE",
] as const satisfies readonly LearningType[];

/** What the address of the catalog keeps. */
export const learningCatalogSearch = z.object({
	search: z.string().optional().catch(undefined),
});

/** What the address of one entry says while the catalog does not have it yet. */
export const catalogEntrySearch = z.object({
	add: z.enum(LEARNING_TYPES).optional().catch(undefined),
	name: z.string().optional().catch(undefined),
});
