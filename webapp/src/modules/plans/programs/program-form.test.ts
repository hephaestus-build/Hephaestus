import { describe, expect, it } from "vitest";

import type { ProgramDocument } from "@/api/types.gen";

import { FINAL_PROJECT, PROGRAM_WITH_PROBLEMS } from "./program-examples";
import {
	mergePrograms,
	type ProgramForm,
	sameProgram,
	toProgramDocument,
	toProgramForm,
	withoutStep,
} from "./program-form";
import { listProblems, placeProblems } from "./program-problems";

const saved = toProgramForm(FINAL_PROJECT);

function renamed(form: ProgramForm, id: string, name: string): ProgramForm {
	return {
		...form,
		steps: form.steps.map((row) => (row.id === id ? { ...row, name } : row)),
	};
}

describe("a program as a form", () => {
	it("saves both kinds of moment and both kinds of step as it read them", () => {
		expect(toProgramDocument(saved)).toStrictEqual({
			...FINAL_PROJECT,
			moments: FINAL_PROJECT.moments?.map((moment) => ({
				...moment,
				time: moment.time?.slice(0, 5),
			})),
		});
	});

	it("keeps the direction and the day itself of a moment around a step", () => {
		const days = [-3, 0, 4];
		const form = toProgramForm({
			moments: days.map((each) => ({
				type: "AROUND_STEP",
				key: `at-${each + 10}`,
				step: "first-demo",
				days: each,
			})),
		});
		expect(form.moments.map(({ side }) => side)).toStrictEqual(["BEFORE", "ON", "AFTER"]);
		expect(toProgramDocument(form).moments).toMatchObject(days.map((each) => ({ days: each })));
	});

	it("reads a draft with missing fields and rows that are null", () => {
		const wire = `{"name":null,"purpose":null,"startsOn":null,"endsOn":null,"timeZone":null,
			"steps":[null,{"key":null,"name":null,"dueOn":null,"dueAfterDays":null}],
			"moments":[null,{"type":"WEEKLY","key":"weekly","day":null,"time":null,"help":null}]}`;
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The wire form of a draft, which the generated type does not describe.
		const form = toProgramForm(JSON.parse(wire) as ProgramDocument);
		expect(form.steps.map(({ name }) => name)).toStrictEqual(["", ""]);
		// A row without a key gets one, so that a save repairs it.
		expect(new Set(toProgramDocument(form).steps?.map(({ key }) => key)).size).toBe(2);
		expect(form.moments).toHaveLength(2);
	});

	it("takes a removed step out of the moments around it", () => {
		const form = withoutStep(saved, "first-demo");
		expect(form.moments.map(({ step }) => step)).toStrictEqual(["", "final-talk", ""]);
	});
});

describe("a program that somebody else changed", () => {
	it("keeps what was typed here and takes over the rest", () => {
		const mine = renamed({ ...saved, name: "Mine" }, "final-talk", "My talk");
		const theirs = {
			...renamed(saved, "first-demo", "Their demo"),
			name: "Theirs",
			purpose: "Their purpose",
		};
		const merged = mergePrograms(saved, mine, theirs);
		expect(merged).toMatchObject({ name: "Mine", purpose: "Their purpose" });
		expect(merged.steps.map(({ name }) => name)).toStrictEqual([
			"Their demo",
			"Feedback from three users",
			"My talk",
		]);
	});

	it("keeps a row that was added or edited here, and drops one that they removed", () => {
		const added = { ...saved.steps[0], id: "added", key: "added", name: "Added here" };
		const mine = renamed(saved, "final-talk", "My talk");
		const merged = mergePrograms(
			saved,
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The first step of the fixture is there.
			{ ...mine, steps: [...mine.steps, added] as ProgramForm["steps"] },
			{ ...saved, steps: [] },
		);
		expect(merged.steps.map(({ name }) => name)).toStrictEqual(["My talk", "Added here"]);
	});

	it("takes their program whole when nothing was typed here", () => {
		const theirs = { ...renamed(saved, "first-demo", "Their demo"), purpose: "", moments: [] };
		expect(sameProgram(mergePrograms(saved, saved, theirs), theirs)).toBe(true);
	});
});

describe("the problems of a saved draft", () => {
	const broken = toProgramForm(PROGRAM_WITH_PROBLEMS.draft);

	it("belong to their fields, and never show a key", () => {
		const { fields, other } = placeProblems(PROGRAM_WITH_PROBLEMS.problems, broken, broken);
		expect([...fields]).toStrictEqual([
			["steps.first-demo.when", "The step must be between the start and the end of the program."],
			["moments.before-the-demo.step", "Choose the step."],
			["moments.start-of-the-week.day", "Choose a day of the week."],
			["moments.start-of-the-week.help", "Say what Hephaestus should help with."],
		]);
		expect(other).toStrictEqual(["This version of the program needs one more thing."]);
		expect(listProblems(fields, broken).map(({ message }) => message)).toStrictEqual([
			"Step 1: The step must be between the start and the end of the program.",
			"Moment 1: Choose the step.",
			"Moment 2: Choose a day of the week.",
			"Moment 2: Say what Hephaestus should help with.",
		]);
	});

	it("stay with their row after an earlier row went, and go with a field that changed", () => {
		const form: ProgramForm = {
			...broken,
			moments: broken.moments.slice(1).map((weekly) => ({ ...weekly, day: "FRIDAY" })),
		};
		const { fields } = placeProblems(PROGRAM_WITH_PROBLEMS.problems, broken, form);
		expect([...fields.keys()]).toStrictEqual([
			"steps.first-demo.when",
			"moments.start-of-the-week.help",
		]);
	});
});
