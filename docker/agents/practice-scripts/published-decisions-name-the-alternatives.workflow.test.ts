import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";
import { fixture, met, outcomes } from "./bundled-workflow-fixture.ts";

const run = fixture("published-decisions-name-the-alternatives");
const primary = {
	kind: "docs.document",
	name: "document.json",
	value: { title: "Choose storage" },
};
const part = {
	title: "Options",
	paths: ["context/document.md"],
	sources: ["docs.document.core"],
	characters: 50,
} as const;
const parts = [part, { ...part, title: "Constraints" }];
const option = {
	path: "context/document.md",
	quote: "We considered SQLite.",
	line: 3,
	call: "options",
};
const reason = {
	...option,
	quote: "SQLite permits only one writer at a time.",
	line: 12,
	call: "constraints",
};

void test("the reason for an alternative can occur in a different section", async () => {
	const { reviewCheck } = await run({
		primary,
		parts,
		reply(options) {
			if (options.phase === "Read the document") {
				return { passages: [options.label === "Options" ? option : reason] };
			}
			assert.deepEqual(z.array(z.json()).parse(options.data), [
				{ passages: [option] },
				{ passages: [reason] },
			]);
			return { ...met, evidence: [option, reason] };
		},
	});
	assert.equal(reviewCheck.outcome, "MET");
	assert.deepEqual(reviewCheck.evidence, [option, reason]);
});

void test("an unread section cannot support an omission, and a title cannot replace body evidence", async () => {
	const title = { path: "context/document.json", quote: "Choose storage" };
	for (const verdict of [{ ...met, evidence: [title] }, outcomes[1]]) {
		const { reviewChecks, corrections } = await run({
			primary,
			parts: [part],
			reply: () => verdict,
		});
		assert.deepEqual(reviewChecks, []);
		assert.match(corrections[0] ?? "", /document body/u);
	}
	await assert.rejects(
		run({
			primary,
			parts,
			reply(options) {
				if (options.label === "Constraints") {
					throw new Error("Unread");
				}
				return options.label === "Options" ? { passages: [option] } : outcomes[1];
			},
		}),
		/whole document/u,
	);
});
