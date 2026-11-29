import assert from "node:assert/strict";
import { test } from "node:test";

import type { SelectionDocument } from "./capture.ts";
import { previewOf } from "./preview.ts";

/** One note and `references` connectors whose ends both name it. */
function connectorsTo(references: number, length: number): SelectionDocument {
	return {
		normalizer: "figma-selection/1",
		elements: [
			{ id: "note", kind: "sticky", parent: null, text: "x".repeat(length) },
			...Array.from({ length: references }, (_, index) => ({
				id: `connector-${index}`,
				kind: "connector" as const,
				parent: null,
				text: "",
				from: "note",
				to: "note",
			})),
		],
		limitations: [],
	};
}

function fastestOfThree(run: () => void): number {
	let fastest = Number.POSITIVE_INFINITY;
	for (const _ of [1, 2, 3]) {
		const start = performance.now();
		run();
		fastest = Math.min(fastest, performance.now() - start);
	}
	return fastest;
}

// From the review of #5577 (Codex probe 91cb809dd7): the preview read a note's whole first line again for every
// connector end that names it. 500 references to 100,000 characters then cost a hundred times 500 references to 1,000.
await test("previewOf: reads a long note once however many connector ends name it", () => {
	const short = connectorsTo(500, 1000);
	const long = connectorsTo(500, 100_000);
	previewOf(short);
	const shortTime = fastestOfThree(() => {
		previewOf(short);
	});
	const longTime = fastestOfThree(() => {
		previewOf(long);
	});

	assert.ok(
		longTime < 10 * shortTime + 100,
		`${longTime} ms for the long note, ${shortTime} ms for the short one`,
	);
});
