import { z } from "zod";
import { id, workflowData } from "#src/platform/runtime/schema.ts";

// Java resolves the practice, kind and event before it asks for a binding check.
const names = z.array(id);
const declarations = z.strictObject({
	inputs: names,
	roles: names,
	kinds: names,
	partTypes: names,
	relations: names,
});
export type Declarations = z.infer<typeof declarations>;
const source = z.string().min(1).max(262_144);
export const draft = z.union([
	z.strictObject({ workflow: id, source, declarations: declarations.optional() }),
	// Without a source, the Workflow uses the standard method.
	z.strictObject({
		workflow: id,
		source: source.optional(),
		data: workflowData,
		declarations: declarations.optional(),
	}),
]);
