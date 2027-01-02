import { defineTool, type ToolExecutionApi } from "@earendil-works/pi-durable";
import { readResult } from "#src/platform/runtime/schema.ts";
import { sha } from "#src/platform/runtime/transport.ts";
import type { Cause } from "#src/reviews/workflows/contract/review.ts";
import {
	readSchemas,
	type ReadName,
	type ReadResult,
} from "#src/reviews/workflows/contract/work.ts";
import type { Java } from "./java.ts";

import { descriptions, readNames, readText } from "#src/context/queries/reads.ts";

export const results = {
	find: readResult("find"),
	open: readResult("open"),
	search: readResult("search"),
	follow: readResult("follow"),
	history: readResult("history"),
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
			callers: ["model"],
			replay: "safe",
			execute: async (input, api) => {
				const result = results[op].parse(await call(op, input, api));
				const text = readText(result);
				return {
					output: [
						{
							type: "text",
							text:
								text.length <= 65_536
									? text
									: "The answer is too large to show. Open one part by its key.",
						},
					],
				};
			},
		});
	});
}
