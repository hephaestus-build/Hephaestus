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
}
export type TeamMentorMessageStatus = "COMPOSED" | "NOT_COMPOSED" | "STALE";

export interface TeamMentorMessageData {
	id: string;
	createdAt: Date;
	status: TeamMentorMessageStatus;
	/** Only when `COMPOSED`. */
	body?: string;
	citations: readonly TeamCitation[];
	answerUse: TeamAnswerUseData;
}
