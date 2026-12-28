import assert from "node:assert/strict";
import { test } from "node:test";

import { checkAnswer, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("validates-and-escapes-untrusted-input");

void test("the second reader must assess every trace and can refute a first-pass concern", async () => {
	const place = { path: "view.ts", line: 12, quote: "setText(userInput)" };
	const flows = [{ input: "userInput", operation: "setText", evidence: [place] }];
	const verdicts = [
		{ index: 0, state: "outside scope", reason: "The API writes plain text.", evidence: [place] },
	];
	const { calls } = await run({
		parts: [{ id: "x", title: "Changed view", sources: ["scm.pull-request.diff"], characters: 17 }],
		async reply(options) {
			switch (options.phase) {
				case "Trace input": {
					return { flows };
				}
				case "Test each trace": {
					assert.deepEqual(options.data, flows);
					assert.equal(
						await checkAnswer(options, { verdicts: [] }),
						"Give one assessment for each trace.",
					);
					return { verdicts };
				}
				case "Judge": {
					assert.deepEqual(options.data, [{ ...verdicts[0], flow: flows[0] }]);
					return { ...met, outcome: "DOES_NOT_APPLY" };
				}
				case undefined: {
					throw new Error("Not implemented yet: undefined case");
				}
				default: {
					throw new Error("Unexpected phase.");
				}
			}
		},
	});
	assert.deepEqual(
		calls.map(({ phase }) => phase),
		["Trace input", "Test each trace", "Judge"],
	);
});
