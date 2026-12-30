import { z } from "zod";
import { CreatePracticeRequestSchema } from "@/api/schemas.gen";

export const reviewSearch = z.object({ view: z.literal("workspace").optional() });

const { slug } = CreatePracticeRequestSchema.properties;
const pattern = new RegExp(slug.pattern, "u");

export function validPracticeSlug(value: string) {
	return value.length <= slug.maxLength && pattern.test(value);
}
