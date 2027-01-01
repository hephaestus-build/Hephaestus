import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";
import { fixture, met, finding } from "./bundled-workflow-fixture.ts";
import { LEFT_OUT_MESSAGE } from "./lib/core/left-out.ts";

const run = fixture("asks-answerable-questions");
const people = [
	{ id: "a", name: "Nori", roles: ["AUTHOR"] },
	{ id: "b", name: "Dana", roles: ["AUTHOR"] },
] as const;
const messages = [
	{ ts: "1", author: "Nori", accountId: "11", text: "Deploy failed. Why?" },
	{ text: LEFT_OUT_MESSAGE },
	{ ts: "3", author: "Dana", accountId: "22", text: "Which job?" },
];
const input = {
	people,
	by: { "11": "a", "22": "b" },
	primary: {
		kind: "conversation",
		name: "conversation_thread.json",
		value: {
			channel: "sample",
			threadTs: "1",
			messages,
			messageCount: messages.length,
			truncated: false,
		},
	},
};
const quote = (index: number) => ({
	path: `context/conversation_thread.json#/messages/${index}/text`,
	line: 1,
	quote: messages[index]?.text,
});

void test("only the author's own question can lead a check, even with other turns as context", async () => {
	const { reviewChecks } = await run({
		...input,
		reply(options, prompt) {
			assert.deepEqual(z.object({ turns: z.array(z.json()) }).parse(options.data).turns, [
				{ by: "a", evidence: quote(0) },
				{ by: "b", evidence: quote(2) },
			]);
			return prompt.includes("person a.")
				? {
						outcome: "NOT_MET",
						reason: "The job is missing.",
						findings: [{ ...finding, evidence: [quote(0), quote(2)] }],
					}
				: { ...met, evidence: [quote(2), quote(0)] };
		},
	});
	assert.deepEqual(
		reviewChecks.map(({ person, outcome }) => [person, outcome]),
		[
			["a", "NOT_MET"],
			["b", "MET"],
		],
	);
	const wrong = await run({ ...input, reply: () => ({ ...met, evidence: [quote(0)] }) });
	assert.match(wrong.corrections[0] ?? "", /own turn/u);
	assert.deepEqual(
		wrong.reviewChecks.map(({ person }) => person),
		["a"],
	);
	const example = { evidence: quote(2), note: "You asked which job." };
	const examples = await run({
		...input,
		reply: (_, prompt) => ({
			...met,
			evidence: prompt.includes("person a.") ? [quote(0), quote(2)] : [quote(2), quote(0)],
			example,
		}),
	});
	assert.match(examples.corrections[0] ?? "", /own turn in the example/u);
	assert.deepEqual(examples.reviewChecks, [
		{
			...met,
			practice: "asks-answerable-questions",
			person: "b",
			evidence: [quote(2), quote(0)],
			example,
		},
	]);
});

void test("a partial thread gives no judgment", async () => {
	const { primary } = input;
	await assert.rejects(
		run({ ...input, primary: { ...primary, value: { ...primary.value, truncated: true } } }),
		/whole thread/u,
	);
});

void test("split reads restore turn order by the original paths and skip withheld turns", async () => {
	const part = {
		title: "Question",
		paths: ["context/conversation_thread.json"],
		sources: ["slack.conversation.thread"],
		characters: 100,
	} as const;
	const { reviewChecks } = await run({
		...input,
		parts: [part, { ...part, title: "Context" }],
		reply(options) {
			if (options.label !== undefined) {
				return { quotes: options.label === "Question" ? [quote(2), quote(0)] : [] };
			}
			assert.deepEqual(options.data, {
				excerpts: true,
				turns: [
					{ by: "a", evidence: quote(0) },
					{ by: "b", evidence: quote(2) },
				],
			});
			return { ...met, evidence: [quote(0)] };
		},
	});
	assert.deepEqual(
		reviewChecks.map(({ person }) => person),
		["a"],
	);
});
