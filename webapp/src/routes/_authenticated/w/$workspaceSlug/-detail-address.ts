import { z } from "zod";
import { CreatePracticeRequestSchema } from "@/api/schemas.gen";

export const reviewSearch = z.object({ view: z.literal("workspace").optional() });

/** The page of an item takes its type as the tools name it: `github.pull_request`. An address from before the types has none. */
export const itemSearch = z.object({ type: z.string().optional().catch(undefined) });

const { slug } = CreatePracticeRequestSchema.properties;
const pattern = new RegExp(slug.pattern, "u");

export function validPracticeSlug(value: string) {
	return value.length <= slug.maxLength && pattern.test(value);
}
