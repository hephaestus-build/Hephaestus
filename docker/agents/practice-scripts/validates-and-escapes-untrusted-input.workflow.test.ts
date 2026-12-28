import assert from "node:assert/strict";
import { test } from "node:test";

import { fixture, numbered, verdicts } from "./bundled-workflow-fixture.ts";

const run = fixture("validates-and-escapes-untrusted-input");
const part = {
	title: "Changed input",
	paths: ["view.ts"],
	sources: ["scm.pull-request.diff"],
	characters: 80,
} as const;
const first = { path: "view.ts", line: 12, quote: "show(item.title)", added: true };
const second = { path: "view.ts", line: 14, quote: "show(item.label)", added: true };
const third = { path: "view.ts", line: 16, quote: "setText(item.name)", added: true };
const flow = (quote: typeof first & { removed?: true }) => ({
	what: quote.quote,
	severity: "MINOR",
	evidence: [quote],
});

void test("two independently confirmed flows survive when the third is refuted", async () => {
	const { result, calls } = await run({
		parts: [{ ...part, sources: [...part.sources], paths: [...part.paths] }],
		reply(options) {
			if (options.phase === "Find") {
				return { flows: [flow(first), flow(second), flow(third)] };
			}
			assert.equal(options.phase, "Refute");
			return {
				verdicts: numbered(options)
					.toReversed()
					.map(({ number }) => ({
						number,
						verdict:
							number === 3
								? { says: "NO_FLOW", why: "The control accepts plain text.", evidence: [third] }
								: { says: "HOLDS", why: "The trace holds." },
					})),
			};
		},
	});
	assert.equal(result.outcome, "NOT_MET");
	assert.deepEqual(
		result.problems.map(({ what }) => what),
		[first.quote, second.quote],
	);
	assert.deepEqual(
		calls.map(({ phase }) => phase),
		["Find", "Refute"],
	);
});

void test("SAFE, NO_FLOW and an unresolved trace give different outcomes", async () => {
	for (const { answer, outcome } of [
		{
			answer: { says: "SAFE", why: "The value uses a typed API.", evidence: [first] },
			outcome: "MET",
		},
		{
			answer: { says: "NO_FLOW", why: "The value is local.", evidence: [first] },
			outcome: "DOES_NOT_APPLY",
		},
		{
			answer: { says: "UNSURE", why: "The type of the input is unclear." },
			outcome: "COULD_NOT_DETERMINE",
		},
	] as const) {
		const { result } = await run({
			parts: [part],
			reply: (options) =>
				options.phase === "Find" ? { flows: [flow(first)] } : verdicts(options, answer),
		});
		assert.equal(result.outcome, outcome);
	}
	const empty = await run({ parts: [part], reply: () => ({ flows: [] }) });
	assert.equal(empty.result.outcome, "DOES_NOT_APPLY");
	assert.equal(empty.calls.length, 1);
});

void test("a removed line cannot establish a new flow", async () => {
	await assert.rejects(
		run({
			parts: [part],
			reply: () => ({ flows: [flow({ ...first, added: false, removed: true })] }),
		}),
		/quotes no added line/u,
	);
});
