import { describe, expect, it } from "vitest";

import type { MentoringPlanDocument } from "@/api/types.gen";

import { FINAL_PROJECT, PLAN_WITH_PROBLEMS } from "./fixtures";
import {
	mergePlans,
	type PlanForm,
	samePlan,
	toPlanDocument,
	toPlanForm,
	withoutMilestone,
} from "./plan-form";
import { placeProblems } from "./plan-problems";

const saved = toPlanForm(FINAL_PROJECT);

function renamed(form: PlanForm, id: string, name: string): PlanForm {
	return {
		...form,
		milestones: form.milestones.map((row) => (row.id === id ? { ...row, name } : row)),
	};
}

describe("a plan as a form", () => {
	it("saves both kinds of moment and both kinds of milestone as it read them", () => {
		expect(toPlanDocument(saved)).toStrictEqual({
			...FINAL_PROJECT,
			moments: FINAL_PROJECT.moments?.map((moment) => ({
				...moment,
				time: moment.time?.slice(0, 5),
			})),
		});
	});

	it("keeps the direction and the day itself of a moment around a milestone", () => {
		const days = [-3, 0, 4];
		const form = toPlanForm({
			moments: days.map((each) => ({
				type: "AROUND_MILESTONE",
				key: `at-${each + 10}`,
				milestone: "first-demo",
				days: each,
			})),
		});
		expect(form.moments.map(({ side }) => side)).toStrictEqual(["BEFORE", "ON", "AFTER"]);
		expect(toPlanDocument(form).moments).toMatchObject(days.map((each) => ({ days: each })));
	});

	it("reads a draft with missing fields and rows that are null", () => {
		const wire = `{"name":null,"goal":null,"startsOn":null,"endsOn":null,"timeZone":null,
			"milestones":[null,{"key":null,"name":null,"date":null,"daysAfterJoining":null}],
			"moments":[null,{"type":"WEEKLY","key":"weekly","day":null,"time":null,"help":null}]}`;
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The wire form of a draft, which the generated type does not describe.
		const form = toPlanForm(JSON.parse(wire) as MentoringPlanDocument);
		expect(form.milestones.map(({ name }) => name)).toStrictEqual(["", ""]);
		// A row without a key gets one, so that a save repairs it.
		expect(new Set(toPlanDocument(form).milestones?.map(({ key }) => key)).size).toBe(2);
		expect(form.moments).toHaveLength(2);
	});

	it("takes a removed milestone out of the moments around it", () => {
		const form = withoutMilestone(saved, "first-demo");
		expect(form.moments.map(({ milestone }) => milestone)).toStrictEqual(["", "final-talk", ""]);
	});
});

describe("a plan that somebody else changed", () => {
	it("keeps what was typed here and takes over the rest", () => {
		const mine = renamed({ ...saved, name: "Mine" }, "final-talk", "My talk");
		const theirs = {
			...renamed(saved, "first-demo", "Their demo"),
			name: "Theirs",
			goal: "Their goal",
		};
		const merged = mergePlans(saved, mine, theirs);
		expect(merged).toMatchObject({ name: "Mine", goal: "Their goal" });
		expect(merged.milestones.map(({ name }) => name)).toStrictEqual([
			"Their demo",
			"Feedback from three users",
			"My talk",
		]);
	});

	it("keeps a row that was added or edited here, and drops one that they removed", () => {
		const added = { ...saved.milestones[0], id: "added", key: "added", name: "Added here" };
		const mine = renamed(saved, "final-talk", "My talk");
		const merged = mergePlans(
			saved,
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The first milestone of the fixture is there.
			{ ...mine, milestones: [...mine.milestones, added] as PlanForm["milestones"] },
			{ ...saved, milestones: [] },
		);
		expect(merged.milestones.map(({ name }) => name)).toStrictEqual(["My talk", "Added here"]);
	});

	it("takes their plan whole when nothing was typed here", () => {
		const theirs = { ...renamed(saved, "first-demo", "Their demo"), goal: "", moments: [] };
		expect(samePlan(mergePlans(saved, saved, theirs), theirs)).toBe(true);
	});
});

describe("the problems of a saved draft", () => {
	const broken = toPlanForm(PLAN_WITH_PROBLEMS.draft);

	it("belong to their fields, and never show a key", () => {
		const { fields, other } = placeProblems(PLAN_WITH_PROBLEMS.problems, broken, broken);
		expect([...fields]).toStrictEqual([
			[
				"milestones.first-demo.when",
				"The milestone must be between the start and the end of the plan.",
			],
			["moments.before-the-demo.milestone", "Choose the milestone."],
			["moments.start-of-the-week.day", "Choose a day of the week."],
			["moments.start-of-the-week.help", "Say what Hephaestus should help with."],
		]);
		expect(other).toStrictEqual(["This version of the plan needs one more thing."]);
	});

	it("stay with their row after an earlier row went, and go with a field that changed", () => {
		const form: PlanForm = {
			...broken,
			moments: broken.moments.slice(1).map((weekly) => ({ ...weekly, day: "FRIDAY" })),
		};
		const { fields } = placeProblems(PLAN_WITH_PROBLEMS.problems, broken, form);
		expect([...fields.keys()]).toStrictEqual([
			"milestones.first-demo.when",
			"moments.start-of-the-week.help",
		]);
	});
});
