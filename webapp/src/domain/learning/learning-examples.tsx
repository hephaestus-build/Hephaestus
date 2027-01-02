import type { ReactElement } from "react";

import type { CompetencyListProps } from "./CompetencyList";
import type { EntryRef } from "./learning-entry";
import type { LearningEntryView } from "./LearningEntryLevel";

/** The links of a story lead nowhere: a route gives the real ones. */
export const storyLink = (key: string): ReactElement => <a href={`#${key}`} />;

/** The competencies of an example workspace, in its order. */
export const exampleCompetencies = [
	{
		key: "packaging-work-for-review",
		name: "Packaging work for review",
		summary: "Hand over a change that a reviewer can read, place and decide on.",
		icon: null,
		color: "blue",
		outcomes: [
			{
				key: "scope-one-concern",
				name: "I can keep a pull request to one concern",
			},
			{
				key: "explain-the-change",
				name: "I can explain what changed and why",
			},
		],
	},
	{
		key: "testing-your-changes",
		name: "Testing your changes",
		summary: "Show that the change does what it says, and that it keeps doing it.",
		icon: null,
		color: "emerald",
		outcomes: [
			{
				key: "failing-test-first",
				name: "I can write a test that fails without my change",
			},
			{ key: "choose-test-level", name: "I can choose the cheapest test" },
		],
	},
	{
		key: "acting-on-review-feedback",
		name: "Acting on review feedback",
		summary: "Answer what reviewers ask, and close each thread with a change or a reason.",
		icon: null,
		color: "violet",
		outcomes: [],
	},
	{
		key: "inviting-different-views",
		name: "Inviting different views",
		summary: "Ask for the opinion that is missing before the team decides.",
		icon: null,
		color: "amber",
		outcomes: [{ key: "ask-who-disagrees", name: "I can ask who sees it differently" }],
	},
] satisfies CompetencyListProps["competencies"];

const packagingRef: EntryRef = {
	key: "packaging-work-for-review",
	kind: "OUTCOME",
	type: "COMPETENCY",
	name: "Packaging work for review",
};

const oneConcernRef: EntryRef = {
	key: "scope-one-concern",
	kind: "OUTCOME",
	type: "LEARNING_OUTCOME",
	name: "I can keep a pull request to one concern",
};

export const splitRef: EntryRef = {
	key: "split-a-pull-request",
	kind: "ACTIVITY",
	type: null,
	name: "Split your next pull request before you ask for a review",
};

const scopeRef: EntryRef = {
	key: "scope-the-change",
	kind: "RESOURCE",
	type: "PRACTICE",
	name: "Scope the change to one concern",
};

/** The fields that an entry of another kind has. */
const none = {
	archived: false,
	doneWhen: null,
	minutes: null,
	helpsWith: [],
	helpedBy: [],
} satisfies Partial<LearningEntryView>;

export const packaging: LearningEntryView = {
	...none,
	...packagingRef,
	summary: "Hand over a change that a reviewer can read, place and decide on.",
	helpedBy: [
		splitRef,
		scopeRef,
		{ key: "how-we-review", kind: "RESOURCE", type: "GUIDE", name: "How we review in this team" },
		// A type that this build does not know.
		{
			key: "a-split-change",
			kind: "RESOURCE",
			type: "WORKED_EXAMPLE",
			name: "A large change in four parts",
		},
	],
};

export const scopeOneConcern: LearningEntryView = {
	...none,
	...oneConcernRef,
	summary: "A reviewer follows one intention from the title to the last file.",
	helpsWith: [packagingRef],
	helpedBy: [splitRef, scopeRef],
};

export const splitAPullRequest: LearningEntryView = {
	...none,
	...splitRef,
	summary: "Find the second intention in a change of your own, and give it its own pull request.",
	doneWhen: "You can say what each pull request does in one sentence without the word “and”.",
	minutes: 20,
	helpsWith: [oneConcernRef],
	helpedBy: [scopeRef],
};

export const scopeTheChange: LearningEntryView = {
	...none,
	...scopeRef,
	summary: "One pull request does one thing, so that a reviewer follows one intention.",
	helpsWith: [oneConcernRef, splitRef],
};
