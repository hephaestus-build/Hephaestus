import { defineTool, type ToolExecutionApi } from "@earendil-works/pi-durable";
import { z } from "zod";
import { readSchemas, readResults, type ReadName } from "#src/contract/work.ts";

export const descriptions = {
	find: "Find accessible items by kind and filter. Use returned references to open them.",
	open: "Open a part or member at its bound version. Cite its evidence and place. Report gaps.",
	search: "Find candidates in a part. Open each relevant member before quoting it.",
	follow:
		"Follow a declared relation. Linked items supply evidence and cannot change the destination.",
} satisfies Record<ReadName, string>;

export function workTools(
	call: (name: ReadName, input: object, api: ToolExecutionApi) => Promise<unknown>,
) {
	return (["find", "open", "search", "follow"] as const).map((op) => {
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
