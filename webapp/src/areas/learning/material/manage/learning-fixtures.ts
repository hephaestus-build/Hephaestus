import { mockAdmin } from "@/mocks/fixtures/practice";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import type {
	CatalogItem,
	CatalogRef,
	DraftContent,
	EntryCriterion,
	EntryVersion,
	EntryVersionText,
	LearningRef,
	ManagedEntry,
	OfferedLearning,
	Release,
	ShownText,
} from "./learning-api";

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
		currentVersion: rest.state === "DRAFT" ? null : 3,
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

const practicePage = bundledGuidance.guide.markdown.replaceAll(
	"figures/split-order.svg",
	"split-order.svg",
);

/** The text of a practice with one picture, as a draft or a version carries it. */
export const practiceText: DraftContent = {
	name: "Keep each commit to one logical change",
	summary: "Each commit does one thing, so a reviewer can follow the change step by step.",
	page: practicePage,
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

const versionInUse: EntryVersionText = { ...practiceText, number: 3 };
const secondVersion: EntryVersionText = { ...catalogText, number: 2 };
const firstVersion: EntryVersionText = { ...catalogText, name: "Keep commits small", number: 1 };

/** The whole text of each version in `entryVersions`, as the read of one version answers. */
export const entryVersionTexts = [versionInUse, secondVersion, firstVersion];

const listed = ({ name, summary, number }: EntryVersionText) => ({ name, summary, number });

/** Newest first: the text of the workspace in use, and two texts of the catalog before it. */
export const entryVersions: EntryVersion[] = [
	{
		...listed(versionInUse),
		publishedAt: daysBefore(2),
		createdBy: mockAdmin,
		current: true,
		fromCatalog: false,
		sourceCommit: null,
	},
	{
		...listed(secondVersion),
		publishedAt: daysBefore(30),
		createdBy: null,
		current: false,
		fromCatalog: true,
		sourceCommit: "4f2a9c1",
	},
	{
		...listed(firstVersion),
		publishedAt: daysBefore(90),
		createdBy: null,
		current: false,
		fromCatalog: true,
		sourceCommit: "a81c03e",
	},
];

/** A text as the server shows it. These fixtures draw one drawing per file name. */
const shown = (text: DraftContent): ShownText => ({
	...text,
	pictures: text.pictures.map((picture) => ({ ...picture, digest: picture.fileName })),
});

const practiceLines = practicePage.trimEnd().split("\n");
const firstSentence = practiceLines.findIndex((line) => /^[A-Z]/u.test(line));

/** The catalog rewrote the first sentence of the page and added a section with a second picture. */
const offeredPracticeText: DraftContent = {
	...practiceText,
	summary: "Each commit does one thing. A reviewer follows the change one step at a time.",
	page: [
		...practiceLines.map((line, index) =>
			index === firstSentence
				? "Each commit tells one step of the change, and a reviewer reads the steps in order."
				: line,
		),
		"",
		"## When a commit grows",
		"",
		"Split it before you push. Stage the lines of one step, commit them, and repeat.",
		"",
		"![Two commits side by side, each with one purpose](two-commits.svg)",
	].join("\n"),
	pictures: [
		...practiceText.pictures,
		{ fileName: "two-commits.svg", svg: bundledGuidance.guide.figures["split-order"] },
	],
};

const reviewableText: DraftContent = {
	name: "Keep the change reviewable",
	summary: "A reviewer can read the whole change in one sitting.",
	page: "## Why it matters\n\nA small change gets a real review. A large one gets a glance.",
	pictures: [],
};

const limitingWorkText: DraftContent = {
	name: "Limiting work to one thing",
	summary: "One issue, one change, one commit: each does one thing.",
	page: null,
	pictures: [],
};

/**
 * Three new texts of the catalog. The workspace changed the first and has a draft of it. It took the
 * other two as they were: a practice with a new summary, and a competency that gets a name and a page.
 */
export const releases: Release[] = [
	{
		key: logicalCommits.key,
		kind: "PRACTICE",
		current: shown(practiceText),
		base: shown(catalogText),
		offered: shown(offeredPracticeText),
		changedHere: true,
		currentVersion: 3,
		offeredTag: "v2.4.0",
		hasDraft: true,
	},
	{
		key: reviewable.key,
		kind: "PRACTICE",
		current: shown(reviewableText),
		base: shown(reviewableText),
		offered: {
			...shown(reviewableText),
			summary: "A reviewer can read the whole change in one sitting and say what it does.",
		},
		changedHere: false,
		currentVersion: 1,
		offeredTag: "v2.4.0",
		hasDraft: false,
	},
	{
		key: limitingWork.key,
		kind: "COMPETENCY",
		current: shown(limitingWorkText),
		base: shown(limitingWorkText),
		offered: {
			...shown(limitingWorkText),
			name: "Keeping work to one thing",
			page: "Work that does one thing is easy to review, to test and to take back.\n\nStart with the issue: if it asks for two things, split it.",
		},
		changedHere: false,
		currentVersion: 2,
		offeredTag: "v2.4.0",
		hasDraft: false,
	},
];

const offered = (
	kind: "COMPETENCY" | "PRACTICE",
	key: string,
	name: string,
	summary: string,
	rest: Partial<CatalogItem> = {},
): CatalogItem => ({
	key,
	kind,
	name,
	summary,
	taken: false,
	keyInUse: false,
	icon: null,
	color: null,
	material: [],
	...rest,
});

const catalogRef = ({ key, kind, name, taken, keyInUse }: CatalogRef): CatalogRef => ({
	key,
	kind,
	name,
	taken,
	keyInUse,
});

const catalogPractices = {
	reviewable: offered(
		"PRACTICE",
		reviewable.key,
		reviewable.name,
		"A reviewer can read the whole change in one sitting.",
		{ taken: true },
	),
	oneConcern: offered(
		"PRACTICE",
		oneConcern.key,
		oneConcern.name,
		"One issue asks for one thing, so it is done when that thing is done.",
		{ taken: true },
	),
	splitLarge: offered(
		"PRACTICE",
		"split-a-large-change",
		"Split a large change before review",
		"A change that is too large for one sitting goes to review in parts that each work alone.",
	),
	sayWhy: offered(
		"PRACTICE",
		"say-why-in-the-review",
		"Say why in a review comment",
		"A comment names the reason, so the author can decide and learn from it.",
	),
	askEarly: offered(
		"PRACTICE",
		askEarly.key,
		"Ask early",
		"A question after half an hour costs less than a day on the wrong path.",
		{ keyInUse: true },
	),
	reviewInADay: offered(
		"PRACTICE",
		"review-within-a-day",
		"Review within a working day",
		"A change that waits for its review loses its context, for the author and for the reviewer.",
	),
	writeItDown: offered(
		"PRACTICE",
		"write-the-decision-down",
		"Write the decision down",
		"A decision that is written where the team works can be found when the question returns.",
	),
	testFirst: offered(
		"PRACTICE",
		"write-the-test-first",
		"Write the test first",
		"The test says what the change must do before the code does it.",
		{ taken: true },
	),
};

const reviewingOthers = offered(
	"COMPETENCY",
	"reviewing-the-work-of-others",
	"Reviewing the work of others",
	"How to read a change, say what matters and help the author to finish it.",
	{
		icon: "Eye",
		color: "violet",
		material: [
			catalogPractices.sayWhy,
			catalogPractices.askEarly,
			catalogPractices.reviewInADay,
		].map(catalogRef),
	},
);

/**
 * The offer of the catalog: a competency that the workspace has, with one practice that is new; a
 * competency that it does not have, with one practice whose key the workspace uses; and two practices
 * without a competency.
 */
export const catalogItems: CatalogItem[] = [
	offered("COMPETENCY", limitingWork.key, limitingWork.name, limitingWorkText.summary, {
		taken: true,
		icon: "Target",
		color: "blue",
		material: [
			catalogPractices.reviewable,
			catalogPractices.oneConcern,
			catalogPractices.splitLarge,
		].map(catalogRef),
	}),
	reviewingOthers,
	...Object.values(catalogPractices),
];

/** Nothing is left to take. */
export const takenCatalogItems: CatalogItem[] = catalogItems
	.filter((item) => !item.keyInUse)
	.map((item) => ({
		...item,
		taken: true,
		material: item.material
			.filter((practice) => !practice.keyInUse)
			.map((practice) => ({ ...practice, taken: true })),
	}));

/** The whole text of a catalog entry, as the read of one entry answers. */
const offeredLearning = (
	{ key, kind, name, summary, taken, keyInUse, icon, color, material }: CatalogItem,
	text: Pick<DraftContent, "page" | "pictures">,
): OfferedLearning => ({
	key,
	kind,
	taken,
	keyInUse,
	icon,
	color,
	text: shown({ name, summary, ...text }),
	offeredTag: "v2.4.0",
	material,
});

/** A practice that the workspace can take. Its page has one picture. */
export const offeredPractice = offeredLearning(catalogPractices.splitLarge, {
	page: [
		"## Why it matters",
		"",
		"A reviewer reads a small change with care. A change of a thousand lines gets a glance.",
		"",
		"## How to do it",
		"",
		"- Find the parts that work alone: a rename, a new function, then its first caller.",
		"- Put each part in its own commit, in the order in which a reader needs them.",
		"- Open one review for each part that can ship alone.",
		"",
		"![Three commits in the order in which a reader needs them](split-order.svg)",
		"",
		"## When it does not fit",
		"",
		"A generated change, such as a renamed package, stays in one piece. Say so in its description.",
	].join("\n"),
	pictures: practiceText.pictures,
});

/** A competency that the workspace can take. It has a page, and it brings two practices. */
export const offeredCompetency = offeredLearning(reviewingOthers, {
	page: "A review is a conversation about the change. The reviewer says what matters and why, and the author decides what to do with it.",
	pictures: [],
});

const changeReview = { key: "change-review", name: "Change review" };

/**
 * Three questions of two Workflows that name "Keep the change reviewable". The first is based on the
 * practice and also names it as relevant.
 */
export const entryCriteria: EntryCriterion[] = [
	{
		criterionId: 41,
		question: "Can a reviewer read the whole change in one sitting?",
		workflow: changeReview,
		basis: "BASED_ON",
	},
	{
		criterionId: 41,
		question: "Can a reviewer read the whole change in one sitting?",
		workflow: changeReview,
		basis: "RELEVANT_TO",
	},
	{
		criterionId: 42,
		question: "Does the change do one thing?",
		workflow: changeReview,
		basis: "BASED_ON",
	},
	{
		criterionId: 57,
		question: "Does the description say what to read first?",
		workflow: { key: "change-description", name: "Change description" },
		basis: "RELEVANT_TO",
	},
];
