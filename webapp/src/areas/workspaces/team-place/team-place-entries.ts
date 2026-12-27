import type { RevisitConclusion } from "@/areas/workspaces/vocabulary/revisit-conclusion-defs";

/**
 * The shapes the team place renders. They mirror the team place DTOs agreed with the server owners, so the route maps
 * the generated types onto them field for field when the endpoints exist.
 */

/**
 * A member as the team place shows them. A "Former member" has left the team and keeps their name: `former` is true and
 * the name stays. An erased member is no member at all: their message is `deleted` and has no author.
 */
export interface TeamMemberRef {
	accountId?: number;
	displayName?: string;
	avatarUrl?: string;
	/** The signed-in member. */
	you: boolean;
	former: boolean;
}

/**
 * What a member's question can still expect from Hephaestus. `WAITING`: an answer can still come. `NOT_ANSWERED`: none
 * comes. A question that has its answer, and a message that is no question, have neither.
 */
export type TeamQuestionAnswerState = "WAITING" | "NOT_ANSWERED";

/**
 * A member's message, under that member's own identity. A deleted message has no author and no text, so nothing shows
 * it as anyone's.
 */
export type TeamMemberMessageData = {
	id: string;
	createdAt: Date;
} & (
	| { deleted: false; author: TeamMemberRef; text: string; answerState?: TeamQuestionAnswerState }
	| { deleted: true; author?: never; text?: never; answerState?: never }
);

/** A message that a member wrote and that is still there. */
export type TeamMemberWords = Extract<TeamMemberMessageData, { deleted: false }>;

/** The element of a reviewed version that a citation opens. The server derived it from the cited text. */
export interface TeamAnchor {
	versionId: string;
	versionSequence: number;
	snapshotId: string;
	elementId: string;
	label: string;
}

/** An element id is unique only in its snapshot, so the key names both. */
export function capturedElementKey({
	snapshotId,
	elementId,
}: Pick<TeamAnchor, "snapshotId" | "elementId">): string {
	return `${snapshotId}:${elementId}`;
}

/**
 * One place in the work that Hephaestus's message cites. A source that is gone is not `available` and has no anchor. An
 * `available` citation without an anchor names no place, which says nothing about whether the work is still there.
 */
export interface TeamCitation {
	observationId: string;
	anchor?: TeamAnchor;
	available: boolean;
}

/** What Hephaestus used for a team message, as counts from rows: never a private conversation. */
export interface TeamAnswerUseData {
	observations: number;
	decisions: number;
	messages: number;
}

/**
 * A real strategy choice that a review leaves the team on one problem, at most one in a message. Hephaestus proposes
 * the options and writes no note: every current member reads a decision note, so the member writes it.
 */
export interface TeamChoicePoint {
	problemId: string;
	/** Two or three. */
	options: readonly { id: string; text: string }[];
	citations: readonly TeamCitation[];
}

/**
 * What a later review shows about a recorded decision. It names the decision record; the note, state and recorder come
 * from that record when it is read, never from a copy.
 */
export interface TeamRevisit {
	decisionId: string;
	decisionRecordId: string;
	conclusion: RevisitConclusion;
	/** Hephaestus's words. */
	statement: string;
	citations: readonly TeamCitation[];
}

/**
 * `COMPOSED`: Hephaestus wrote the message. `NOT_COMPOSED`: it did not, and the cause stays on the record.
 * `STALE`: something it rests on is gone, such as a cited source or the problem of its choice. The server redacts it:
 * no words, citations, choice or revisits, and an empty list of what it used. Every citation of a `COMPOSED` message is
 * available: a cited source that goes makes the whole message `STALE`.
 */
export type TeamMentorMessageStatus = "COMPOSED" | "NOT_COMPOSED" | "STALE";

/** Hephaestus in a team place thread: the feedback posted at a review's seal, or an answer to a member's question. */
export interface TeamMentorMessageData {
	seq: number;
	id: string;
	kind: "REVIEW_FEEDBACK" | "ANSWER";
	createdAt: Date;
	status: TeamMentorMessageStatus;
	/** Only when `COMPOSED`. */
	body?: string;
	citations: readonly TeamCitation[];
	choicePoint?: TeamChoicePoint;
	revisits: readonly TeamRevisit[];
	answerUse: TeamAnswerUseData;
}

/** One message of a review's discussion, as the page lists it. */
export type TeamEntryData =
	| { kind: "MEMBER"; message: TeamMemberMessageData }
	| { kind: "MENTOR"; message: TeamMentorMessageData };

/** How a member is named: by their name, which a member who left keeps. A name that never arrived reads "Former member". */
export function memberName(member: TeamMemberRef): string {
	return member.displayName ?? "Former member";
}
