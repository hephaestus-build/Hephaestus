import { expect, it } from "vitest";

import type { LearningOutcome, LinkedLearningEntry, ReviewQuestion } from "@/api/types.gen";

import { developmentAreas, entryQuestions, thingsToTry } from "./development-areas";

const ref = (
	key: string,
	type: LinkedLearningEntry["type"],
	kind: LinkedLearningEntry["kind"] = "OUTCOME",
): LinkedLearningEntry => ({
	key,
	name: key,
	summary: "",
	type,
	kind,
	state: "ACTIVE",
	minutes: null,
	source: null,
});

const entry = (
	key: string,
	type: LearningOutcome["type"],
	helpedBy: LinkedLearningEntry[] = [],
): LearningOutcome => ({
	key,
	name: key,
	summary: "",
	type,
	icon: null,
	color: null,
	helpedBy,
	helpsWith: [],
});

const question = (id: number, outcomes: string[], fields: Partial<ReviewQuestion> = {}) => ({
	id,
	question: `Question ${id}`,
	asked: true,
	status: "MIXED" as const,
	outcomes,
	basedOn: [],
	relevantTo: [],
	work: { met: 1, partlyMet: 0, notMet: 1, inconclusive: 0, notApplicable: 0 },
	...fields,
});

const keys = (questions: readonly { key: string }[]) => questions.map(({ key }) => key);

it("puts each question under what it counts for, and keeps the rest in sight", () => {
	const { competencies, other } = developmentAreas(
		[
			entry("testing", "COMPETENCY", [
				ref("failing-test-first", "LEARNING_OUTCOME"),
				ref("test-guide", "GUIDE", "RESOURCE"),
			]),
			entry("design", "COMPETENCY"),
			entry("failing-test-first", "LEARNING_OUTCOME"),
			entry("loose", "LEARNING_OUTCOME"),
		],
		[
			question(1, ["failing-test-first", "testing"], { change: "IMPROVING" }),
			question(2, ["testing"]),
			question(3, ["loose"]),
			question(4, []),
			question(5, ["testing"], { status: undefined }),
		],
	);

	expect(
		competencies.map(({ key, questions, outcomes }) => ({
			key,
			questions: keys(questions),
			outcomes: outcomes.map((outcome) => [outcome.key, keys(outcome.questions)]),
		})),
	).toStrictEqual([
		{ key: "testing", questions: ["1", "2"], outcomes: [["failing-test-first", ["1"]]] },
		{ key: "design", questions: [], outcomes: [] },
	]);
	expect(competencies[0]?.questions[0]).toStrictEqual({
		key: "1",
		question: "Question 1",
		status: "MIXED",
		change: "IMPROVING",
	});
	expect(keys(other)).toStrictEqual(["3", "4"]);
});

it("gives an activity and a resource the questions that name them, and an outcome only those that count", () => {
	const learning = [entry("testing", "COMPETENCY")];
	const reviewed = [
		question(1, ["testing"], { basedOn: ["write-the-test-first"] }),
		question(2, [], { relevantTo: ["testing", "split-a-change"] }),
	];
	const of = (key: string) => keys(entryQuestions(key, learning, reviewed));

	expect(of("testing")).toStrictEqual(["1"]);
	expect(of("write-the-test-first")).toStrictEqual(["1"]);
	expect(of("split-a-change")).toStrictEqual(["2"]);
});

it("offers activities before resources, once each, also from the learning outcomes of a competency", () => {
	const guide = ref("test-guide", "GUIDE", "RESOURCE");
	const outcome = entry("failing-test-first", "LEARNING_OUTCOME", [
		guide,
		ref("break-one-line", "ACTIVITY", "ACTIVITY"),
	]);
	const competency = entry("testing", "COMPETENCY", [
		ref("failing-test-first", "LEARNING_OUTCOME"),
		guide,
	]);
	const learning = [competency, outcome];

	expect(keys(thingsToTry(competency, learning))).toStrictEqual(["break-one-line", "test-guide"]);
	expect(keys(thingsToTry(outcome, learning))).toStrictEqual(["break-one-line", "test-guide"]);
});
