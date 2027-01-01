import { z } from "zod";
import { id } from "#src/platform/runtime/schema.ts";

// Java resolves the practice, kind and event before it asks for a binding check.
const names = z.array(id);
const declarations = z.strictObject({
	inputs: names,
	roles: names,
	kinds: names,
	parts: names,
	relations: names,
});
export type Declarations = z.infer<typeof declarations>;
export const draft = z.strictObject({
	workflow: id,
	source: z.string().min(1).max(262_144),
	declarations: declarations.optional(),
});
