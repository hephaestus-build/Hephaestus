import { competencies, storyLink } from "@/domain/learning/competency-examples";

import type { FocusCompetency, FocusItem, InFocusProps } from "./InFocus";

const [packaging, testing, acting, inviting] = competencies;

export const packagingWithAGoal = {
	id: "goal-packaging",
	startedBy: "PERSON",
	competency: packaging ?? { key: "", name: "", icon: null, color: null },
	words: "Keep each pull request to one concern, so that a review takes one sitting.",
} satisfies FocusItem;

export const testingWithoutAGoal = {
	id: "goal-testing",
	startedBy: "PERSON",
	competency: testing ?? { key: "", name: "", icon: null, color: null },
} satisfies FocusItem;

export const goalWithoutACompetency = {
	id: "goal-design-decisions",
	startedBy: "HEPHAESTUS",
	words: "Explain my design decisions in the description before I ask for a review.",
} satisfies FocusItem;

export const focusItems: FocusItem[] = [
	packagingWithAGoal,
	testingWithoutAGoal,
	goalWithoutACompetency,
];

/** The questions of each competency, as the read of all competencies gives them. */
export const questionsByCompetency: InFocusProps["questions"] = new Map(
	competencies.map((competency) => [competency.key, competency.questions]),
);

/** Every competency, for a reader with nothing in focus. */
export const everyChoice: FocusCompetency[] = competencies;

/** The competencies that are not in focus yet. */
export const focusChoices: FocusCompetency[] = [acting, inviting].flatMap((competency) =>
	competency === undefined ? [] : [competency],
);

export const goalsLink = storyLink("goals-and-preferences");
