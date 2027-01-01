import { mockAdmin } from "@/mocks/fixtures/practice";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import type { LearningRef, ManagedEntry } from "./learning-api";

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
