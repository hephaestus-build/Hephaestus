import assert from "node:assert/strict";
import { test } from "node:test";

// oxlint-disable-next-line import/no-unassigned-import -- Registers the workflow package resolver.
import "./bundled-workflow-fixture.ts";

import { bindWorkflow, type runtime } from "./lib/runtime.ts";
import type { Part, Practice } from "./lib/workflow.ts";

async function defaultReview(
	practice: Practice,
	parts: Part[],
	agent: ReturnType<typeof runtime>["agent"],
	lines: string[] = [],
) {
	bindWorkflow({
		work: {
			kind: "scm.pull_request_review",
			name: "Invoice review",
			parts: async () => parts,
			as: () => {
				throw new Error("Unexpected typed record read.");
			},
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		dataBytes: 10_000,
		workBytes: () => 0,
		log: (line) => {
			lines.push(line);
		},
		failed: (label) => {
			lines.push(`${label} failed`);
		},
		save: async () => {
			throw new Error("Unexpected check save.");
		},
		workflow: async () => {
			throw new Error("Unexpected workflow call.");
		},
		agent,
	});
	const { default: review } =
		// oxlint-disable-next-line import/no-relative-parent-imports -- Exercise the shipped workflow with the fixture runtime.
		await import("../../../server/application/src/main/resources/workflows/default.ts");
	return review({ practices: [practice], people: practice.people });
}

void test("the default workflow judges two reviewers of one practice", async () => {
	const prompts: string[] = [];
	const practice = {
		key: "leaves-useful-specific-review-comments",
		name: "Leave useful review comments",
		text: "Name a concrete change in the review.",
		workflow: "default",
		people: [
			{ id: "a1", name: "Cam", roles: ["REVIEWER"] },
			{ id: "b2", name: "Dana", roles: ["REVIEWER"] },
		],
		sources: [],
	} satisfies Practice;
	const reviewChecks = await defaultReview(practice, [], async (prompt) => {
		prompts.push(prompt);
		return { outcome: "MET", reason: "The comment says what to change." };
	});

	assert.match(prompts[0] ?? "", /what the practice asks of person a1\./u);
	assert.match(prompts[1] ?? "", /what the practice asks of person b2\./u);
	for (const prompt of prompts) {
		assert.match(
			prompt,
			/The practice decides which sources count, even if someone else wrote them/u,
		);
		assert.match(prompt, /this person's own words or actions, only theirs count/u);
		assert.match(prompt, /Do not supply an explanation that the sources do not contain/u);
		assert.doesNotMatch(prompt, /the work as a whole/u);
		assert.ok(prompt.includes(`${practice.text}\n\n## The reason field`));
	}
	assert.deepEqual(
		reviewChecks.map(({ practice: key, person }) => [key, person]),
		[
			[practice.key, "a1"],
			[practice.key, "b2"],
		],
	);
});

void test("notes that no agent chose from reach the judge", async () => {
	const practice = {
		key: "explains-the-change",
		name: "Explain the change",
		text: "Say why the change is needed.",
		workflow: "default",
		people: [],
		sources: [],
	} satisfies Practice;
	const parts = ["first", "second"].map((title) => ({
		title,
		sources: [],
		paths: [`${title}.md`],
		characters: 10,
	}));
	const judged: unknown[] = [];
	const lines: string[] = [];
	let choices = 0;
	const reviewChecks = await defaultReview(
		practice,
		parts,
		async (prompt, { label, phase, data } = {}) => {
			if (phase === "Judge") {
				assert.match(prompt, /the work as a whole/u);
				assert.doesNotMatch(prompt, /The practice decides which sources count/u);
				judged.push(data);
				return { outcome: "MET", reason: "The text says why." };
			}
			if (data === undefined) {
				assert.ok(label !== undefined && label.length > 0);
				return {
					notes: Array.from({ length: 14 }, (_, line) => ({
						evidence: { path: `${label}.md`, line: line + 1, quote: "Because" },
						says: `${label} `.repeat(60).slice(0, 400),
					})),
				};
			}
			choices += 1;
			if (choices === 2) {
				throw new Error("The model did not answer.");
			}
			return { keep: [0] };
		},
		lines,
	);

	assert.equal(reviewChecks.length, 1);
	const notes = JSON.stringify(judged);
	for (let line = 8; line <= 14; line += 1) {
		assert.ok(notes.includes(`"path":"second.md","line":${line},`), `note ${line} is gone`);
	}
	assert.match(lines.join("\n"), /The agent of 1 of 2 groups failed/u);
});
