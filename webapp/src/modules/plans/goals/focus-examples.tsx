import { competencies } from "@/domain/learning/competency-examples";
import { splitRef, storyLink } from "@/domain/learning/learning-examples";

import {
	type FocusChoice,
	type FocusItem,
	type FocusOutcome,
	InFocus,
	type InFocusProps,
} from "./InFocus";

const [packaging, testing] = competencies;

const competency = (from: typeof packaging): FocusOutcome => ({
	key: from?.key ?? "",
	type: "COMPETENCY",
	name: from?.name ?? "",
	icon: from?.icon ?? null,
	color: from?.color ?? null,
	partOf: [],
});

export const packagingWithAGoal = {
	id: "goal-packaging",
	startedBy: "PERSON",
	outcome: competency(packaging),
	words: "Keep each pull request to one concern, so that a review takes one sitting.",
} satisfies FocusItem;

export const testingWithoutAGoal = {
	id: "goal-testing",
	startedBy: "PERSON",
	outcome: competency(testing),
} satisfies FocusItem;

/** A learning outcome that the reader chose. It says what they want to be able to do. */
export const failingTestFirst = {
	id: "goal-failing-test",
	startedBy: "PERSON",
	outcome: {
		key: "failing-test-first",
		type: "LEARNING_OUTCOME",
		name: "I can write a test that fails without my change",
		icon: null,
		color: null,
		partOf: ["Testing your changes"],
	},
} satisfies FocusItem;

export const goalInOwnWords = {
	id: "goal-design-decisions",
	startedBy: "HEPHAESTUS",
	words: "Explain my design decisions in the description before I ask for a review.",
} satisfies FocusItem;

export const focusItems: FocusItem[] = [
	packagingWithAGoal,
	testingWithoutAGoal,
	failingTestFirst,
	goalInOwnWords,
];

/** The questions of each outcome, as the read of all competencies gives them. */
export const questionsByOutcome: InFocusProps["questions"] = new Map(
	competencies
		.flatMap((one) => [one, ...one.outcomes])
		.map((outcome) => [outcome.key, outcome.questions]),
);

/** One thing to try for the first competency. */
export const tryNext: InFocusProps["tryNext"] = new Map([
	[packagingWithAGoal.outcome.key, splitRef],
]);

const choicesWithout = (inFocus: readonly string[]): FocusChoice[] =>
	competencies.map(({ key, name, icon, color, outcomes }) => ({
		key,
		name,
		icon,
		color,
		inFocus: inFocus.includes(key),
		outcomes: outcomes.map((outcome) => ({
			key: outcome.key,
			name: outcome.name,
			inFocus: inFocus.includes(outcome.key),
		})),
	}));

/** The choices of a reader with nothing in focus. */
export const everyChoice = choicesWithout([]);

/** The choices beside `focusItems`. */
export const focusChoices = choicesWithout(
	[packagingWithAGoal, testingWithoutAGoal, failingTestFirst].map(({ outcome }) => outcome.key),
);

/** Every competency and learning outcome is in focus already. */
export const noChoiceLeft = choicesWithout(
	competencies.flatMap((one) => [one.key, ...one.outcomes.map(({ key }) => key)]),
);

export const goalsLink = storyLink("goals-and-preferences");

const ignore = () => undefined;

/** The section on a page that it shares with others. Its own stories show what each action does. */
export function FocusExample(props: Partial<InFocusProps>) {
	return (
		<InFocus
			items={focusItems}
			choices={focusChoices}
			entryLink={storyLink}
			goalsLink={goalsLink}
			tryNext={tryNext}
			onChoose={ignore}
			onWriteGoal={ignore}
			onReached={ignore}
			onRemove={ignore}
			state={{ status: "ready" }}
			{...props}
		/>
	);
}
