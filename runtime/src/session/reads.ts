import { defineTool, type ToolExecutionApi } from "@earendil-works/pi-durable";
import { z } from "zod";
import { readSchemas, readResults, type ReadName } from "#src/contract/work.ts";
import { readResult } from "#src/schema.ts";

import { descriptions, readNames } from "#src/reads.ts";

export const results = {
	find: readResult("find"),
	open: readResult("open"),
	search: readResult("search"),
	follow: readResult("follow"),
};

export function workTools(
	call: (name: ReadName, input: object, api: ToolExecutionApi) => Promise<unknown>,
) {
	return readNames.map((op) => {
		const parameters = readSchemas[op];
		return defineTool({
			name: op,
			description: descriptions[op],
			parameters,
			callers: ["model", "tools"],
			replay: "safe",
			structuredOutputSchema: readResults[op],
			execute: async (input, api) => {
				const result = z.json().parse(await call(op, input, api));
				const text = JSON.stringify(result);
				return {
					structuredOutput: result,
					output: [
						{
							type: "text",
							text:
								text.length <= 65_536
									? text
									: "The part is too large to show. Open a smaller member.",
						},
					],
				};
			},
		});
	});
}
