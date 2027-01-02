import type {
	AccountRef,
	CatalogItem,
	CatalogRef,
	LearningContent,
	LearningRef,
	LearningRelease,
	LearningType,
	LearningVersion,
	LearningVersionText,
	ManagedLearningEntry,
	OfferedLearning,
	ShownText,
} from "@/api/types.gen";
import { exampleWireReference } from "@/stories/integrations/test-data";
import { shippedPractice } from "@/stories/practice-guidance-story-mock-data";
import { daysBefore, hoursBefore } from "@/stories/story-clock";

import { kindOf } from "./learning-examples";
import { firstText } from "./what-helps";

export const mockAdmin: AccountRef = {
	id: "7",
	displayName: "Ada Lovelace",
	status: "ACTIVE",
	identities: [
		{
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "person",
				id: "ada",
				nativeLabel: "ada",
				title: "Ada Lovelace",
			}),
		},
	],
};

const ref = ({ key, kind, type, name, state }: LearningRef): LearningRef => ({
	key,
	kind,
	type,
	name,
	state,
});

function entry(
	type: LearningType,
	key: string,
	name: string,
	rest: Partial<ManagedLearningEntry> = {},
): ManagedLearningEntry {
	return {
		key,
		kind: kindOf(type),
		type,
		name,
		state: "ACTIVE",
		position: null,
		origin: "CATALOG",
		releaseOffered: false,
		currentVersion: rest.state === "DRAFT" ? null : 3,
		draft: null,
		icon: null,
		color: null,
		helpsWith: [],
		helpedBy: [],
		namedBy: [],
		...rest,
	};
}

const reviewable = entry("PRACTICE", "keep-the-change-reviewable", "Keep the change reviewable");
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
);
const testTheChange = entry("PRACTICE", "test-what-you-change", "Test what you change", {
	state: "ARCHIVED",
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
});
const workingTogether = entry("COMPETENCY", "working-together", "Working together", {
	position: 3,
	origin: "OWN",
	state: "DRAFT",
	draft: { revision: 1, updatedAt: daysBefore(3), updatedBy: mockAdmin },
});

const splitAChange = entry(
	"LEARNING_OUTCOME",
	"make-parts-that-work-alone",
	"Split a large change into parts that each work alone",
);
const nameTheReason = entry(
	"LEARNING_OUTCOME",
	"name-the-reason",
	"Name the reason in a review comment",
	{ origin: "OWN" },
);
const splitOne = entry("ACTIVITY", "split-your-next-change", "Split your next change", {
	releaseOffered: true,
});
const reviewTogether = entry("ACTIVITY", "review-together", "Review one change together", {
	origin: "OWN",
	state: "DRAFT",
	draft: { revision: 2, updatedAt: hoursBefore(5), updatedBy: mockAdmin },
});
const stackedChanges = entry("GUIDE", "stacked-changes", "How to stack changes");
const splitMigration = entry("EXAMPLE", "a-split-migration", "A migration in three changes", {
	origin: "OWN",
});
const theLostWeek = entry("CASE", "the-lost-week", "The week that one large change cost", {
	origin: "OWN",
	state: "ARCHIVED",
});

/** Links each entry with what it helps with in both directions, as the server answers. */
function linked(
	links: readonly (readonly [ManagedLearningEntry, readonly ManagedLearningEntry[]])[],
	loose: readonly ManagedLearningEntry[],
): ManagedLearningEntry[] {
	const all = [
		...new Set([...links.flatMap(([target, helpers]) => [target, ...helpers]), ...loose]),
	];
	return all.map((one) => ({
		...one,
		helpedBy: links.filter(([target]) => target === one).flatMap(([, helpers]) => helpers.map(ref)),
		helpsWith: links.filter(([, helpers]) => helpers.includes(one)).map(([target]) => ref(target)),
	}));
}

/**
 * Four competencies, two learning outcomes, two activities and ten resources. "Keep functions small
 * and single-purpose" helps with two competencies. "Name the reason in a review comment" and "Ask
 * early when you are stuck" help with nothing.
 */
export const managedEntries = linked(
	[
		[limitingWork, [splitAChange, reviewable, oneConcern, logicalCommits, smallFunctions]],
		[maintainableCode, [smallFunctions]],
		[testing, [testTheChange]],
		[workingTogether, [pairOnRisk]],
		[splitAChange, [splitOne, reviewable, stackedChanges, splitMigration, theLostWeek]],
		[nameTheReason, [reviewTogether]],
		[splitOne, [stackedChanges]],
	],
	[askEarly],
);

export const entryByKey = (key: string): ManagedLearningEntry => {
	const found = managedEntries.find((candidate) => candidate.key === key);
	if (found === undefined) {
		throw new Error(`The Learning fixtures have no entry ${key}`);
	}
	return found;
};

/** A second admin, for a draft that somebody else saved. */
export const otherAdmin: AccountRef = { ...mockAdmin, id: "8", displayName: "Grace Hopper" };

const practicePage = shippedPractice.page;

/** The text of a practice with one picture, as a draft or a version carries it. */
export const practiceText: LearningContent = {
	...firstText("PRACTICE", "Keep each commit to one logical change"),
	summary: "Each commit does one thing, so a reviewer can follow the change step by step.",
	page: practicePage,
	pictures: [
		{ fileName: "split-order.svg", svg: shippedPractice.splitOrder },
		{ fileName: "visual.svg", svg: shippedPractice.visual.svg },
	],
};

/** A competency can have no page. */
export const competencyText: LearningContent = {
	...firstText("COMPETENCY", "Working together"),
	summary: "How a team shares work, asks for help and decides.",
	page: null,
	pictures: [],
};

const catalogText: LearningContent = {
	...practiceText,
	summary: "Each commit does one thing.",
	page: "## How to do it\n\nCommit one logical change at a time.",
	pictures: [],
};

const versionInUse: LearningVersionText = { ...practiceText, number: 3 };
const secondVersion: LearningVersionText = { ...catalogText, number: 2 };
const firstVersion: LearningVersionText = { ...catalogText, name: "Keep commits small", number: 1 };

/** The whole text of each version in `entryVersions`, as the read of one version answers. */
export const entryVersionTexts = [versionInUse, secondVersion, firstVersion];

const listed = ({ name, summary, number }: LearningVersionText) => ({ name, summary, number });

/** Newest first: the text of the workspace in use, and two texts of the catalog before it. */
export const entryVersions: LearningVersion[] = [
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
const shown = (text: LearningContent): ShownText => ({
	...text,
	pictures: text.pictures.map((picture) => ({ ...picture, digest: picture.fileName })),
});

const practiceLines = practicePage.trimEnd().split("\n");
const firstSentence = practiceLines.findIndex((line) => /^[A-Z]/u.test(line));

/** The catalog rewrote the first sentence of the page and added a section with a second picture. */
const offeredPracticeText: LearningContent = {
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
		{ fileName: "two-commits.svg", svg: shippedPractice.splitOrder },
	],
};

const reviewableText: LearningContent = {
	...firstText("PRACTICE", "Keep the change reviewable"),
	summary: "A reviewer can read the whole change in one sitting.",
	page: "## Why it matters\n\nA small change gets a real review. A large one gets a glance.",
	pictures: [],
};

const limitingWorkText: LearningContent = {
	...firstText("COMPETENCY", "Limiting work to one thing"),
	summary: "One issue, one change, one commit: each does one thing.",
	page: null,
	pictures: [],
};

/**
 * Three new texts of the catalog. The workspace changed the first and has a draft of it. It took the
 * other two as they were: a practice with a new summary, and a competency that gets a name and a page.
 */
export const releases: LearningRelease[] = [
	{
		key: logicalCommits.key,
		kind: "RESOURCE",
		type: "PRACTICE",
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
		kind: "RESOURCE",
		type: "PRACTICE",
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
		kind: "OUTCOME",
		type: "COMPETENCY",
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
	type: LearningType,
	key: string,
	name: string,
	summary: string,
	rest: Partial<CatalogItem> = {},
): CatalogItem => ({
	key,
	kind: kindOf(type),
	type,
	name,
	summary,
	taken: false,
	keyInUse: false,
	icon: null,
	color: null,
	helpedBy: [],
	...rest,
});

const catalogRef = ({ key, kind, type, name, taken, keyInUse }: CatalogRef): CatalogRef => ({
	key,
	kind,
	type,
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

const catalogSteps = {
	commentOnce: offered(
		"ACTIVITY",
		"give-one-reason",
		"Give one reason in your next review",
		"Pick the comment that matters most, and say why it matters.",
	),
	nameReasons: offered(
		"LEARNING_OUTCOME",
		"say-why-it-matters",
		"Say why a change matters in a review",
		"A comment that an author can act on without a second question.",
	),
};
catalogSteps.nameReasons.helpedBy = [catalogSteps.commentOnce, catalogPractices.sayWhy].map(
	catalogRef,
);

const reviewingOthers = offered(
	"COMPETENCY",
	"reviewing-the-work-of-others",
	"Reviewing the work of others",
	"How to read a change, say what matters and help the author to finish it.",
	{
		icon: "Eye",
		color: "violet",
		helpedBy: [
			catalogSteps.nameReasons,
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
		helpedBy: [
			catalogPractices.reviewable,
			catalogPractices.oneConcern,
			catalogPractices.splitLarge,
		].map(catalogRef),
	}),
	reviewingOthers,
	...Object.values(catalogSteps),
	...Object.values(catalogPractices),
];

/** Nothing is left to take. */
export const takenCatalogItems: CatalogItem[] = catalogItems
	.filter((item) => !item.keyInUse)
	.map((item) => ({
		...item,
		taken: true,
		helpedBy: item.helpedBy
			.filter((practice) => !practice.keyInUse)
			.map((practice) => ({ ...practice, taken: true })),
	}));

/** The whole text of a catalog entry, as the read of one entry answers. */
const offeredLearning = (
	{ key, kind, type, name, summary, taken, keyInUse, icon, color, helpedBy }: CatalogItem,
	text: Partial<LearningContent>,
): OfferedLearning => ({
	key,
	kind,
	type,
	taken,
	keyInUse,
	icon,
	color,
	text: shown({ ...firstText(type, name), summary, ...text }),
	offeredTag: "v2.4.0",
	helpedBy,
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
