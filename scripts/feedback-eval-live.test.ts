import assert from "node:assert/strict";
import { test } from "node:test";

import { feedbackProof } from "./feedback-eval/workflow-proof.ts";

void test("the live adapter sends one reader and keeps its output and model name", async (t) => {
	const requests: string[] = [];
	t.mock.method(globalThis, "fetch", async (_url: string, init?: RequestInit) => {
		const body = init?.body;
		if (typeof body !== "string") {
			assert.fail("The adapter sent no JSON request.");
		}
		requests.push(body);
		let answer: unknown = { text: "Record the retry outcome.", results: ["work-retry"], notes: [] };
		if (body.includes("marigold-checkpoint")) {
			assert.doesNotMatch(body, /violet-checkpoint|the public retry queue/u);
			answer = {
				cards: [
					{
						practice: "record-retry-outcomes",
						title: "Record retry outcomes",
						text: "Use the marigold-checkpoint in both paths.",
						results: ["page-one-import"],
					},
				],
			};
		} else if (body.includes("violet-checkpoint")) {
			assert.doesNotMatch(body, /marigold-checkpoint|the public retry queue/u);
			answer = {
				cards: [
					{
						practice: "record-retry-outcomes",
						title: "Record retry outcomes",
						text: "Use the violet-checkpoint in both paths.",
						results: ["page-two-import"],
					},
				],
			};
		} else if (body.includes("The work records every retry outcome.")) {
			answer = { nothing: true };
		}
		return Response.json({
			model: "fixture-model",
			choices: [{ message: { content: JSON.stringify(answer) } }],
		});
	});

	const result = await feedbackProof({
		url: "https://model.example.invalid/v1/chat/completions",
		key: "fixture-key",
		model: {
			id: "fixture-alias",
			reasoningEffort: "MEDIUM",
			maxOutputTokens: 200,
			endpointSha256: "fixture",
		},
		calls: 6,
	});

	assert.equal(requests.length, 6);
	assert.deepEqual(
		result.cases.map((row) => row.readers.map((reader) => reader.status)),
		[["WRITTEN"], ["WRITTEN", "WRITTEN", "WRITTEN"], ["NOTHING_TO_SAY"], ["FAILED"]],
	);
	assert.ok(
		result.cases.every((row) =>
			row.readers.every((reader) => reader.model.includes("fixture-model")),
		),
	);
	assert.ok(Object.values(result.privacy).every(Boolean));
});
