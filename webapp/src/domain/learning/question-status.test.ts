import { describe, expect, it } from "vitest";

import {
	type CountedQuestion,
	countedQuestion,
	countQuestionStatuses,
	distinctQuestions,
	type OwnQuestion,
	questionStatusSegments,
} from "./question-status";

const own: OwnQuestion = {
	key: "one-concern",
	question: "Does the pull request keep to one concern?",
	status: "NEEDS_ATTENTION",
	change: "IMPROVING",
};

describe("countedQuestion", () => {
	it("leaves the status and the change of its source behind", () => {
		const counted = countedQuestion({ ...own, checks: 72 });
		expect(Object.keys(counted)).toStrictEqual(["key", "question", "checks"]);
	});

	it("is the only way to a counted question: a spread object does not compile", () => {
		// A type that names two fields hides the status that the object still carries.
		const narrowed: Pick<OwnQuestion, "key" | "question"> = own;
		// @ts-expect-error -- Without the mark of countedQuestion this is no counted question.
		const smuggled: CountedQuestion = { ...narrowed, checks: 72 };
		expect(smuggled).toHaveProperty("status", "NEEDS_ATTENTION");
	});
});

describe("countQuestionStatuses", () => {
	it("counts a question that two competencies share once", () => {
		expect(
			countQuestionStatuses([
				{ key: "one-concern", status: "GOING_WELL" },
				{ key: "says-why", status: "MIXED" },
				{ key: "one-concern", status: "GOING_WELL" },
			]),
		).toStrictEqual({ GOING_WELL: 1, MIXED: 1 });
	});
});

describe("distinctQuestions", () => {
	it("keeps each question once, in the order in which it first came", () => {
		expect(
			distinctQuestions([{ key: "one-concern" }, { key: "says-why" }, { key: "one-concern" }]),
		).toStrictEqual([{ key: "one-concern" }, { key: "says-why" }]);
	});
});

describe("questionStatusSegments", () => {
	it("puts what needs attention first and leaves out a status that no question has", () => {
		expect(
			questionStatusSegments({
				NOT_ENOUGH_YET: 2,
				GOING_WELL: 3,
				MIXED: 0,
				NEEDS_ATTENTION: 1,
			}).map(({ status, count }) => [status, count]),
		).toStrictEqual([
			["NEEDS_ATTENTION", 1],
			["GOING_WELL", 3],
			["NOT_ENOUGH_YET", 2],
		]);
	});

	it("counts a status that this build does not name as Unknown, so the parts add up", () => {
		// `countQuestionStatuses` keys a count by the value that came, also one from a newer server.
		const counts = Object.fromEntries([
			["GOING_WELL", 1],
			["FUTURE", 1],
			["LATER", 1],
		]);
		expect(
			questionStatusSegments(counts).map(({ status, count, label }) => [status, count, label]),
		).toStrictEqual([
			["GOING_WELL", 1, "Going well"],
			["UNKNOWN", 2, "Unknown"],
		]);
	});
});
