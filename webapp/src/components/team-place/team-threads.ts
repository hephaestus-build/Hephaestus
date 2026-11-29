/**
 * Whether a review's version can still open. `UNAVAILABLE` does not say why: telling other members that a version was
 * erased would tell them that a person erased their data.
 */
export type TeamVersionState = "AVAILABLE" | "UNAVAILABLE";

/**
 * A sealed review of the team's work, with its review discussion: one discussion for each review, from its seal.
 * January has no other thread.
 */
export interface TeamThreadData {
	reviewId: string;
	versionNumber: number;
	versionState: TeamVersionState;
	/** The reviewed version's title. It is version content, so an unavailable version has none. */
	itemTitle?: string;
	sealedAt: Date;
}

/** The review's name, such as "Journey map, version 2", or only its version once the title is gone. */
export function threadTitle(thread: TeamThreadData): string {
	return thread.itemTitle === undefined
		? `Version ${thread.versionNumber}`
		: `${thread.itemTitle}, version ${thread.versionNumber}`;
}

/** The line that replaces the reviewed version's content once it is gone. */
export const EVIDENCE_GONE = "Evidence no longer available";
