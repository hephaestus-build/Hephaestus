import type { Goal } from "@/api/types.gen";

/** A goal that the person wrote in a workspace. It counts there. */
export const GOAL = {
	id: "goal",
	revision: 3,
	words: "Write review comments that say why a change matters.",
	startedBy: "PERSON",
	state: "ACTIVE",
	workspace: { deleted: false, slug: "acme", name: "Acme" },
	everywhere: false,
} as const satisfies Goal;

export const EVERYWHERE = {
	...GOAL,
	id: "everywhere",
	words: "Keep one topic in each change.",
	startedBy: "HEPHAESTUS",
	everywhere: true,
} as const satisfies Goal;

/** A goal from the page of the account, before the person joined a workspace. */
export const NOWHERE: Goal = {
	...GOAL,
	id: "nowhere",
	words: "Explain each test I add.",
	state: "REACHED",
	workspace: undefined,
};

/** A goal without words of its own. It counts only where its outcome is. */
export const OUTCOME_GOAL: Goal = {
	...GOAL,
	id: "outcome",
	words: undefined,
	outcomeChosenAs: "Testing",
	outcome: { key: "testing", type: "COMPETENCY", name: "Testing" },
};

export const OF_DELETED_WORKSPACE: Goal = {
	...GOAL,
	id: "deleted",
	words: "Ask for help early.",
	workspace: { deleted: true },
};
