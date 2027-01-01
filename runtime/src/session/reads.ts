import { defineTool, type ToolExecutionApi } from "@earendil-works/pi-durable";
import { z } from "zod";
import type { Cause } from "#src/contract/review.ts";
import { readSchemas, readResults, type ReadName, type ReadResult } from "#src/contract/work.ts";
import { readResult } from "#src/schema.ts";
import { sha } from "#src/transport.ts";
import type { Java } from "./java.ts";

import { descriptions, readNames, readText } from "#src/reads.ts";

export const results = {
	find: readResult("find"),
	open: readResult("open"),
	search: readResult("search"),
	follow: readResult("follow"),
};

export async function readWork(
	java: Java,
	{ turn, cause }: { turn: string; cause: Cause },
	op: ReadName,
	input: object,
	api: ToolExecutionApi,
) {
	const key = await sha(JSON.stringify([java.address, turn, api.taskId, api.callId]));
	return java.call<ReadResult<ReadName>>(op, { input, cause, turn }, results[op], key);
}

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
				const result = results[op].parse(await call(op, input, api));
				const text = readText(result);
				return {
					structuredOutput: z.json().parse(result),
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
