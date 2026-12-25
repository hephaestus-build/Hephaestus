import type { TeamProjectPerson, TeamProjectRow, TeamReviewPractice } from "./team-projects";

/** Synthetic people only. */
export const ADA: TeamProjectPerson = { accountId: 1, displayName: "Ada Lovelace" };
export const ALAN: TeamProjectPerson = { accountId: 2, displayName: "Alan Turing" };
export const GRACE: TeamProjectPerson = {
	accountId: 3,
	displayName: "Grace Hopper",
	login: "ghopper",
};

export const WAYFINDING: TeamProjectRow = {
	id: "c1000000-0000-4000-8000-000000000001",
	name: "Wayfinding",
	members: [ADA, ALAN],
};

export const EMPTY_TEAM: TeamProjectRow = {
	id: "c1000000-0000-4000-8000-000000000002",
	name: "Canteen",
	members: [],
};

/** Active practices of the workspace: two that Hephaestus reviews on team work, one that people review, one on other work. */
export const BOARD_CLARITY: TeamReviewPractice = {
	id: 11,
	slug: "board-clarity",
	kind: "team.board",
	name: "Board clarity",
	teamWork: true,
	reviewedBy: "HEPHAESTUS",
	stopped: false,
};
export const BOARD_LABELS: TeamReviewPractice = {
	id: 12,
	slug: "board-labels",
	kind: "team.board",
	name: "Meaningful labels",
	teamWork: true,
	reviewedBy: "HEPHAESTUS",
	stopped: false,
};
export const FACILITATION: TeamReviewPractice = {
	id: 13,
	slug: "facilitation-notes",
	kind: "team.board",
	name: "Facilitation notes",
	teamWork: true,
	reviewedBy: "PEOPLE",
	stopped: false,
};
export const PR_DESCRIPTION: TeamReviewPractice = {
	id: 21,
	slug: "pr-description",
	kind: "scm.pull_request",
	name: "Pull request description",
	teamWork: false,
	reviewedBy: "HEPHAESTUS",
	stopped: false,
};
/** Team work of another kind: one offer cannot mix it with a board. */
export const MODEL_FIT: TeamReviewPractice = {
	id: 14,
	slug: "model-fit",
	kind: "team.model",
	name: "Model fit",
	teamWork: true,
	reviewedBy: "HEPHAESTUS",
	stopped: false,
};
export const PRACTICES = [
	BOARD_CLARITY,
	BOARD_LABELS,
	FACILITATION,
	PR_DESCRIPTION,
	MODEL_FIT,
] as const;

const SETUP_ID = "d1000000-0000-4000-8000-000000000001";

/** A team whose setup names two practices that Hephaestus reviews. */
export const OFFERED: TeamProjectRow = {
	...WAYFINDING,
	reviewSetup: { setupId: SETUP_ID, practiceSlugs: ["board-clarity", "board-labels"] },
};

/** A team whose setup keeps a practice that people review, so Hephaestus gives no review for it. */
export const WITH_PRACTICE_OF_PEOPLE: TeamProjectRow = {
	...WAYFINDING,
	reviewSetup: { setupId: SETUP_ID, practiceSlugs: ["board-clarity", "facilitation-notes"] },
};

/** A team whose setup has only practices that Hephaestus no longer reviews. */
export const NONE_REVIEWED: TeamProjectRow = {
	...EMPTY_TEAM,
	reviewSetup: { setupId: SETUP_ID, practiceSlugs: ["facilitation-notes"] },
};
