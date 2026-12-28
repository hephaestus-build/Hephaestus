import { defineWorkflow } from "@hephaestus/practice-scripts";
// @ts-expect-error The board record schema is private.
import { boardRecordSchema } from "@hephaestus/practice-scripts/board";
// @ts-expect-error The chat record schema is private.
import { threadRecordSchema } from "@hephaestus/practice-scripts/chat";
// @ts-expect-error The document record schema is private.
import { documentRecordSchema } from "@hephaestus/practice-scripts/docs";
// @ts-expect-error Direct model helpers are private.
import * as models from "@hephaestus/practice-scripts/models";

/** What the public API does not offer. `tsc` fails if one of these starts to compile. */
export default defineWorkflow(async (ctx) => {
	// @ts-expect-error A direct model is not part of the public API.
	void ctx.models;
	// @ts-expect-error The attempt's budget is not part of the public API.
	void ctx.budget;
	// @ts-expect-error The time is not part of the public API.
	void ctx.now;
	await ctx.read("read-item", async (from) => {
		// @ts-expect-error Evidence tools are not part of the public API.
		void from.evidence.tools;
	});
});

void [models, threadRecordSchema, documentRecordSchema, boardRecordSchema];
