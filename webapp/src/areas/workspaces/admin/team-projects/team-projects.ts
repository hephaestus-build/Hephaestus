import type { ReviewedByKind } from "@/api/types.gen";

/** A workspace member as the staff screen lists them. */
export interface TeamProjectPerson {
	accountId: number;
	displayName: string;
	/** Tells two members with one name apart before an admin grants one of them access. */
	login?: string;
	avatarUrl?: string;
}

/** A member's name, with their login when they have one. */
export function personLabel(person: TeamProjectPerson): string {
	return person.login === undefined
		? person.displayName
		: `${person.displayName} (${person.login})`;
}

/**
 * A team project as a workspace admin sees it: that it exists and its members. Never its messages, decisions or
 * versions.
 */
export interface TeamProjectRow {
	id: string;
	name: string;
	members: readonly TeamProjectPerson[];
	/** Absent while the team has none. A setup stands until the next offer or a withdrawal. */
	reviewSetup?: TeamReviewSetupRow;
}

/** The practices of a team's review setup, by slug. */
export interface TeamReviewSetupRow {
	setupId: string;
	practiceSlugs: readonly string[];
}

/** A practice in use in the workspace, as the review setup names it. */
export interface TeamReviewPractice {
	/** What an offer sends. */
	id: number;
	slug: string;
	name: string;
	/** The kind of work it reviews. One offer holds practices of one kind. */
	kind: string;
	/** Whether it reviews team work. The server refuses an offer of any other practice. */
	teamWork: boolean;
	reviewedBy: ReviewedByKind;
	/** An admin stopped it, so it gets no review until an admin resumes it. */
	stopped: boolean;
}

/** A review gives feedback on a practice only while Hephaestus reviews it and no admin stopped it. */
export const isReviewedByHephaestus = (practice: TeamReviewPractice) =>
	practice.reviewedBy === "HEPHAESTUS" && !practice.stopped;
