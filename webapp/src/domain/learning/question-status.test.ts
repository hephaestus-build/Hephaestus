import { describe, expect, it } from "vitest";

import {
	countQuestionStatuses,
	distinctQuestions,
	questionStatusSegments,
} from "./question-status";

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
});
