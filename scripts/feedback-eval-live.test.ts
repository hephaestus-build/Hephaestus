import assert from "node:assert/strict";
import { test } from "node:test";

import { feedbackProof } from "./feedback-eval/workflow-proof.ts";

void test("the live adapter sends reader-specific input and keeps the served model and answer", async (t) => {
	const requests: string[] = [];
	t.mock.method(globalThis, "fetch", async (url: string, init?: RequestInit) => {
		const body = init?.body;
		if (typeof body !== "string") {
			assert.fail("The adapter sent no JSON request.");
		}
		requests.push(body);
		if (new URL(url).port === "0") {
			assert.equal(new Headers(init?.headers).get("Authorization"), null);
			throw new TypeError("The synthetic endpoint could not be reached.");
		}
		let answer: unknown = { text: "Record the retry outcome.", results: ["work-retry"], notes: [] };
		if (body.includes("cache-checkpoint")) {
			assert.doesNotMatch(body, /violet|The public retry queue/u);
			assert.match(body, /onWork.*Record the retry outcome/u);
			assert.match(body, /Cache cleanup #31.*Warm start #28/u);
			answer = {
				cards: [
					{
						practice: "keep-checkpoint-identities",
						title: "Keep one identity",
						text: "The marigold reset and Cache cleanup #31 both disconnect the recorded events.",
						results: ["cache-checkpoint"],
					},
				],
			};
		} else if (body.includes("report-import")) {
			assert.doesNotMatch(body, /marigold|The public retry queue/u);
			assert.ok(!body.includes(String.raw`\"onWork\":`));
			assert.match(body, /Send reports #18.*Report backfill #14/u);
			answer = {
				cards: [
					{
						practice: "verify-checksums",
						title: "Check before loading",
						text: "The violet import and Send reports #18 both use the artifact before validating it.",
						results: ["report-import"],
					},
				],
			};
		} else if (body.includes("redacted-outcome")) {
			assert.match(body, /repeated-missing-outcome.*redacted-outcome.*incorrect-clock/u);
			answer = {
				cards: [
					{
						practice: "record-retry-outcomes",
						title: "Check what each retry record says",
						text: "The queue omits the outcome. Reminder reporting #19 stores a full name in reminders/audit.ts. Ticket events #16 uses the planned time in tickets/record.ts.",
						nextStep: "Check one retry record against the completed operation.",
						results: ["repeated-missing-outcome"],
					},
				],
			};
		} else if (body.includes("repeated-missing-outcome")) {
			assert.match(body, /said.*Record whether retries succeeded or ran out/u);
			answer = { nothing: true };
		} else if (body.includes("retry-reminder")) {
			assert.match(body, /finishWelcomeRetry.*finishReminder/u);
			assert.match(body, /onWork.*Record the final failure in finishWelcomeRetry/u);
			answer = {
				cards: [
					{
						practice: "record-retry-outcomes",
						title: "Keep the last outcome",
						text: "The Welcome handler and Reminder delivery #9 both lose the last outcome.",
						results: ["retry-notification"],
					},
				],
			};
		} else if (body.includes("retry-notification")) {
			assert.match(body, /commentAtPlace/u);
			answer = {
				text: "Record the final failure in finishWelcomeRetry.",
				results: ["retry-notification"],
				notes: [],
			};
		} else {
			assert.doesNotMatch(body, /marigold|violet|onWork/u);
		}
		return Response.json({
			model: "fixture-model",
			choices: [{ message: { content: JSON.stringify(answer) } }],
		});
	});

	const result = await feedbackProof(
		{
			url: "https://model.example.invalid/v1/chat/completions",
			key: "fixture-key",
			model: {
				id: "fixture-alias",
				reasoningEffort: "MEDIUM",
				maxOutputTokens: 200,
				endpointSha256: "fixture",
			},
			calls: 6,
		},
		10,
	);

	assert.equal(requests.length, 40);
	assert.equal(requests.filter((body) => body.includes("retry-reminder")).length, 11);
	assert.equal(
		requests.filter(
			(body) => body.includes("retry-notification") && !body.includes("retry-reminder"),
		).length,
		1,
	);
	assert.deepEqual(
		result.cases.map((row) => row.readers.map((reader) => reader.status)),
		[
			["WRITTEN"],
			["WRITTEN", "WRITTEN", "WRITTEN"],
			["WRITTEN"],
			["NOTHING_TO_SAY"],
			["FAILED"],
			["WRITTEN", "WRITTEN"],
			["FAILED"],
		],
	);
	for (const row of result.cases) {
		for (const reader of row.readers) {
			assert.ok((reader.input?.prompt.length ?? 0) > 0);
			assert.deepEqual(reader.model, row.case === "connection-failed" ? [] : ["fixture-model"]);
		}
	}
	assert.equal(result.cases.at(-1)?.providerFailed, true);
	assert.ok(Object.values(result.privacy).every(Boolean));
	const samples = result.samples?.cases;
	assert.ok(samples);
	for (const { case: name, attempts } of samples) {
		for (const { place, checks, earlier, said, input } of attempts) {
			assert.ok(input);
			assert.ok(input.prompt.includes(`"checks":${JSON.stringify(checks)}`));
			if (name === "nothing-to-say") {
				assert.equal(place, "WORK");
				assert.equal(said?.length, 1);
				assert.ok(input.prompt.includes(`"said":${JSON.stringify(said)}`));
			} else {
				assert.equal(place, "PAGE");
				assert.ok(input.prompt.includes(`"earlier":${JSON.stringify(earlier)}`));
			}
		}
	}
	assert.deepEqual(
		samples.map(({ case: name, cards, written, nothingToSay, failed, attempts }) => ({
			name,
			cards,
			written,
			nothingToSay,
			failed,
			replies: attempts.filter(({ modelCalls }) => modelCalls?.[0]?.output !== undefined).length,
		})),
		[
			{
				name: "different-problems-in-one-practice",
				cards: 10,
				written: 10,
				nothingToSay: 0,
				failed: 0,
				replies: 10,
			},
			{ name: "nothing-to-say", cards: 0, written: 0, nothingToSay: 10, failed: 0, replies: 10 },
			{
				name: "work-and-page-with-a-place",
				cards: 10,
				written: 10,
				nothingToSay: 0,
				failed: 0,
				replies: 10,
			},
		],
	);
});
