import { assert, describe, expect, it } from "vitest";

import type { Practice } from "@/api/types.gen";

import { buildFeedbackModeFixture } from "./fixtures";
import {
	countOverrides,
	groupPracticesByGroup,
	isOverridden,
	practiceName,
	practiceWorkCopy,
	reviewedByHephaestus,
	UNASSIGNED_GROUP_KEY,
	workspaceWorkCopy,
} from "./practice-feedback-mode-model";

const fixture = buildFeedbackModeFixture({
	workspaceDefault: "OFF",
	groups: [
		{
			slug: "hygiene",
			name: "Hygiene",
			practices: [{ name: "One" }, { name: "Two", override: "AUTOMATIC" }],
		},
		{ slug: "testing", name: "Testing", override: "OFF", practices: [{ name: "Three" }] },
		{ slug: null, name: null, practices: [{ name: "Four" }] },
	],
});

const names = (practices: readonly Practice[]) =>
	practices.map((practice) => practiceName(practice));

describe("groupPracticesByGroup", () => {
	it("keeps the saved group order and counts each group's effective feedback modes", () => {
		const groups = groupPracticesByGroup(fixture.groups, fixture.practices);

		expect(groups.map((group) => group.name)).toStrictEqual(["Hygiene", "Testing", "Unassigned"]);
		const [hygiene, testing] = groups;
		assert(hygiene);
		assert(testing);
		expect(hygiene.counts).toStrictEqual({ OFF: 1, ON_REQUEST: 0, AUTOMATIC: 1 });
		expect(testing.counts).toStrictEqual({ OFF: 1, ON_REQUEST: 0, AUTOMATIC: 0 });
	});

	it("keys the no-group bucket so it can be rendered, and leaves it without a group", () => {
		const unassigned = groupPracticesByGroup(fixture.groups, fixture.practices).at(-1);
		assert(unassigned);

		expect(unassigned.key).toBe(UNASSIGNED_GROUP_KEY);
		expect(unassigned.group).toBeNull();
		expect(names(unassigned.practices)).toStrictEqual(["Four"]);
	});

	it("keeps a group with no practices, so it stays in the saved order", () => {
		const empty = buildFeedbackModeFixture({
			groups: [{ slug: "quiet", name: "Quiet", override: "OFF", practices: [] }],
		});

		const groups = groupPracticesByGroup(empty.groups, empty.practices);

		expect(groups).toHaveLength(1);
		expect(groups[0]?.practices).toStrictEqual([]);
		expect(groups[0]?.group?.slug).toBe("quiet");
	});
});

describe("the overrides-only filter", () => {
	const filtered = groupPracticesByGroup(fixture.groups, fixture.practices, {
		overridesOnly: true,
	});

	it("keeps only the practices somebody set by hand", () => {
		expect(names(filtered.flatMap((group) => group.practices))).toStrictEqual(["Two", "Three"]);
	});

	it("drops the no-group bucket, which cannot hold a feedback mode of its own", () => {
		expect(filtered.some((group) => group.group === null)).toBe(false);
	});
});

describe("isOverridden", () => {
	it("reads the level that chose the feedback mode", () => {
		const [one, two] = fixture.practices;
		assert(one);
		assert(two);
		expect(isOverridden(one.feedbackMode, "PRACTICE")).toBe(false);
		expect(isOverridden(two.feedbackMode, "PRACTICE")).toBe(true);
	});
});

describe("countOverrides", () => {
	it("counts practices with a chosen mode", () => {
		expect(countOverrides(fixture.practices)).toBe(2);
	});
});

describe("reviewedByHephaestus", () => {
	it("tells reviewed by people or nobody apart from a practice that Hephaestus reviews", () => {
		const others = buildFeedbackModeFixture({
			groups: [
				{
					slug: "a",
					name: "A",
					practices: [
						{ name: "People", reviewedBy: "PEOPLE" },
						{ name: "Nobody", reviewedBy: "NOBODY" },
					],
				},
			],
		});

		expect(others.practices.map(reviewedByHephaestus)).toStrictEqual([false, false]);
		expect(fixture.practices.map(reviewedByHephaestus)).toStrictEqual([true, true, true, true]);
	});
});

const build = (
	workCopy: boolean,
	practiceChoice: { override?: "AUTOMATIC"; workCopy: boolean },
) => {
	const practiceFixture = buildFeedbackModeFixture({
		workspaceDefault: "AUTOMATIC",
		workCopy,
		groups: [{ slug: "hygiene", name: "Hygiene", practices: [{ name: "One", ...practiceChoice }] }],
	});
	const [practice] = practiceFixture.practices;
	assert(practice);
	return practiceWorkCopy(practice, workspaceWorkCopy(practiceFixture.practiceSettings));
};

describe("work copy", () => {
	it("lets a practice narrow the workspace's choice", () => {
		expect(build(true, { override: "AUTOMATIC", workCopy: true }).allowed).toBe(true);
		expect(build(true, { override: "AUTOMATIC", workCopy: false }).allowed).toBe(false);
	});

	it("keeps copies off when the workspace turns them off", () => {
		expect(build(false, { override: "AUTOMATIC", workCopy: true })).toStrictEqual({
			allowed: false,
			lock: "workspace",
		});
	});

	it("uses the workspace choice when the practice follows it", () => {
		expect(build(true, { workCopy: false }).allowed).toBe(true);
	});
});
