import { mockAdmin } from "@/mocks/fixtures/practice";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import type { DraftContent, EntryVersion, LearningRef, ManagedEntry } from "./learning-api";

const ref = ({ key, kind, name, state }: LearningRef): LearningRef => ({ key, kind, name, state });

function entry(
	kind: "COMPETENCY" | "PRACTICE",
	key: string,
	name: string,
	rest: Partial<ManagedEntry> = {},
): ManagedEntry {
	return {
		key,
		kind,
		name,
		state: "ACTIVE",
		position: null,
		origin: "CATALOG",
		releaseOffered: false,
		draft: null,
		icon: null,
		color: null,
		material: [],
		competencies: [],
		namedBy: [],
		...rest,
	};
}

const reviewable = entry("PRACTICE", "keep-the-change-reviewable", "Keep the change reviewable", {
	namedBy: ["CRITERION", "CHECK", "FINDING"],
});
const oneConcern = entry(
	"PRACTICE",
	"keep-the-issue-to-one-concern",
	"Keep the issue to one concern",
);
const logicalCommits = entry(
	"PRACTICE",
	"keep-each-commit-to-one-logical-change",
	"Keep each commit to one logical change",
	{
		origin: "CHANGED_HERE",
		draft: { revision: 3, updatedAt: hoursBefore(2), updatedBy: mockAdmin },
	},
);
const smallFunctions = entry(
	"PRACTICE",
	"keep-functions-small",
	"Keep functions small and single-purpose",
	{ namedBy: ["CRITERION"] },
);
const testTheChange = entry("PRACTICE", "test-what-you-change", "Test what you change", {
	state: "ARCHIVED",
	namedBy: ["CHECK"],
});
const pairOnRisk = entry("PRACTICE", "pair-on-risky-changes", "Pair on risky changes", {
	origin: "OWN",
	state: "DRAFT",
	draft: { revision: 1, updatedAt: daysBefore(3), updatedBy: null },
});
const askEarly = entry("PRACTICE", "ask-early", "Ask early when you are stuck", { origin: "OWN" });

const limitingWork = entry(
	"COMPETENCY",
	"limiting-work-to-one-thing",
	"Limiting work to one thing",
	{
		position: 0,
		icon: "Target",
		color: "blue",
	},
);
const maintainableCode = entry(
	"COMPETENCY",
	"writing-maintainable-code",
	"Writing maintainable code",
	{ position: 1, icon: "Wrench", color: "green", origin: "CHANGED_HERE" },
);
const testing = entry("COMPETENCY", "testing-your-changes", "Testing your changes", {
	position: 2,
	state: "ARCHIVED",
	namedBy: ["FINDING"],
});
const workingTogether = entry("COMPETENCY", "working-together", "Working together", {
	position: 3,
	origin: "OWN",
	state: "DRAFT",
	draft: { revision: 1, updatedAt: daysBefore(3), updatedBy: mockAdmin },
});

/** Links each practice to its competencies in both directions, as the server answers. */
function linked(
	places: readonly (readonly [ManagedEntry, readonly ManagedEntry[]])[],
	loose: readonly ManagedEntry[],
): ManagedEntry[] {
	const material = [...new Set(places.flatMap(([, practices]) => practices))];
	return [
		...places.map(([competency, practices]) => ({ ...competency, material: practices.map(ref) })),
		...[...material, ...loose].map((practice) => ({
			...practice,
			competencies: places
				.filter(([, practices]) => practices.includes(practice))
				.map(([competency]) => ref(competency)),
		})),
	];
}

/**
 * Four competencies and seven practices. "Keep functions small and single-purpose" stands under two
 * competencies, and "Ask early when you are stuck" under none.
 */
export const managedEntries = linked(
	[
		[limitingWork, [reviewable, oneConcern, logicalCommits, smallFunctions]],
		[maintainableCode, [smallFunctions]],
		[testing, [testTheChange]],
		[workingTogether, [pairOnRisk]],
	],
	[askEarly],
);

export const entryByKey = (key: string): ManagedEntry => {
	const found = managedEntries.find((candidate) => candidate.key === key);
	if (found === undefined) {
		throw new Error(`The Learning fixtures have no entry ${key}`);
	}
	return found;
};

/** A second admin, for a draft that somebody else saved. */
export const otherAdmin: typeof mockAdmin = { ...mockAdmin, id: "8", displayName: "Grace Hopper" };

/** The text of a practice with one picture, as a draft or a version carries it. */
export const practiceText: DraftContent = {
	name: "Keep each commit to one logical change",
	summary: "Each commit does one thing, so a reviewer can follow the change step by step.",
	page: bundledGuidance.guide.markdown.replaceAll("figures/split-order.svg", "split-order.svg"),
	pictures: [{ fileName: "split-order.svg", svg: bundledGuidance.guide.figures["split-order"] }],
};

/** A competency can have no page. */
export const competencyText: DraftContent = {
	name: "Working together",
	summary: "How a team shares work, asks for help and decides.",
	page: null,
	pictures: [],
};

const catalogText: DraftContent = {
	...practiceText,
	summary: "Each commit does one thing.",
	page: "## How to do it\n\nCommit one logical change at a time.",
	pictures: [],
};

/** Newest first: the text of the workspace in use, and two texts of the catalog before it. */
export const entryVersions: EntryVersion[] = [
	{
		...practiceText,
		number: 3,
		publishedAt: daysBefore(2),
		createdBy: mockAdmin,
		current: true,
		fromCatalog: false,
		sourceCommit: null,
	},
	{
		...catalogText,
		number: 2,
		publishedAt: daysBefore(30),
		createdBy: null,
		current: false,
		fromCatalog: true,
		sourceCommit: "4f2a9c1",
	},
	{
		...catalogText,
		name: "Keep commits small",
		number: 1,
		publishedAt: daysBefore(90),
		createdBy: null,
		current: false,
		fromCatalog: true,
		sourceCommit: "a81c03e",
	},
];
