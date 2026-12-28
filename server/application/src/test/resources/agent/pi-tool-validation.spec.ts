import assert from "node:assert/strict";
import { test } from "node:test";

import { z } from "zod";

import { answerArguments } from "../../../main/resources/agent/pi-tool-validation.ts";
import {
	answerShape,
	shapeRefusal,
} from "../../../main/resources/agent/work/practice-scripts/host/answer-shape.ts";
import {
	evidence,
	result,
	RESULT_DESCRIPTION,
} from "../../../main/resources/agent/work/practice-scripts/lib/result.ts";

const place = { path: "board.txt", quote: "Decide the date", line: 1 };
const receipt = [place];
const reason = "The board names the decision.";
const schema = z.toJSONSchema(result, { io: "input" });

void test("the fixed outcome determines how to decode every result list", () => {
	const input = answerArguments(schema);
	assert.deepEqual(
		input.parse({ answer: { outcome: "MET", reason, evidence: JSON.stringify(receipt) } }),
		{ outcome: "MET", reason, evidence: receipt },
	);
	const problem = { what: "The decision has no date.", severity: "MINOR", evidence: receipt };
	assert.deepEqual(
		input.parse({
			answer: {
				outcome: "NOT_MET",
				reason,
				problems: JSON.stringify([{ ...problem, evidence: JSON.stringify(receipt) }]),
			},
		}),
		{ outcome: "NOT_MET", reason, problems: [problem] },
	);
	assert.deepEqual(
		input.parse({
			answer: { outcome: "DOES_NOT_APPLY", reason, evidence: JSON.stringify(receipt) },
		}),
		{ outcome: "DOES_NOT_APPLY", reason, evidence: receipt },
	);
	const open = [{ question: "Which date?", settledBy: "A calendar entry." }];
	const couldNotDetermine = {
		outcome: "COULD_NOT_DETERMINE",
		reason,
		open: JSON.stringify(open),
		evidence: JSON.stringify(receipt),
	};
	const wanted = { outcome: "COULD_NOT_DETERMINE", reason, open, evidence: receipt };
	assert.deepEqual(input.parse({ answer: couldNotDetermine }), wanted);
	assert.deepEqual(answerShape(z.json().parse(schema), couldNotDetermine).normalized, wanted);
});

void test("an ordinary union still leaves conflicting repairs alone", () => {
	const ordinary = z.toJSONSchema(
		z.union([
			z.object({ evidence: z.array(evidence) }),
			z.object({ evidence: z.array(evidence), open: z.array(z.string()) }),
		]),
		{ io: "input" },
	);
	const value = { evidence: JSON.stringify(receipt), open: '["When?"]' };
	assert.deepEqual(answerArguments(ordinary).parse({ answer: value }), value);
	assert.deepEqual(answerShape(z.json().parse(ordinary), value).normalized, value);

	const nullable = z.toJSONSchema(
		z.union([z.object({ note: z.string().optional() }), z.object({ note: z.null() })]),
		{ io: "input" },
	);
	assert.deepEqual(answerShape(z.json().parse(nullable), { note: null }).normalized, {
		note: null,
	});
});

void test("the host checks a nested result in the matching arm of a partly tagged union", () => {
	const embedded = z.toJSONSchema(
		z.union([z.object({ kind: z.literal("review"), result }), z.object({ notice: z.string() })]),
		{ io: "input" },
	);
	const accepted = { outcome: "MET", reason, evidence: receipt };
	assert.deepEqual(
		answerShape(z.json().parse(embedded), { kind: "review", result: accepted }).described(
			RESULT_DESCRIPTION,
		),
		[{ path: "answer.result", value: accepted }],
	);
});

void test("an absent or unknown fixed value names its field and allowed values", () => {
	const expected =
		'answer.outcome: expected one of "MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"';
	assert.equal(
		answerShape(z.json().parse(schema), { reason }).refusal,
		`${expected}, received a missing field.`,
	);
	assert.equal(
		answerShape(z.json().parse(schema), { outcome: "OTHER", reason }).refusal,
		`${expected}, received text.`,
	);
});

void test("a shape refusal identifies the field and the expected and received types", () => {
	const value = { problems: [{ evidence: "a quote" }] };
	const parsed = z
		.object({ problems: z.array(z.object({ evidence: z.array(evidence) })) })
		.safeParse(value);
	assert.ok(!parsed.success);
	assert.equal(
		shapeRefusal(parsed.error, value),
		"answer.problems[0].evidence: expected a list, received text.",
	);
});
