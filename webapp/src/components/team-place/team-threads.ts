interface TeamReview {
	reviewId: string;
	versionNumber: number;
	sealedAt: Date;
}

/**
 * A sealed review of the team's work, with its review discussion: one discussion for each review, from its seal.
 * January has no other thread. The reviewed version's title is version content, so a review whose content is
 * `UNAVAILABLE` has none. `UNAVAILABLE` does not say why: telling other members that a version was erased would tell
 * them that a person erased their data.
 */
export type TeamThreadData =
	| (TeamReview & { contentState: "SHOWN"; itemTitle: string })
	| (TeamReview & { contentState: "UNAVAILABLE" });

/** The review's name, such as "Journey map, version 2", or only its version once the title is gone. */
export function threadTitle(thread: TeamThreadData): string {
	return thread.contentState === "SHOWN"
		? `${thread.itemTitle}, version ${thread.versionNumber}`
		: `Version ${thread.versionNumber}`;
}

/** The line that replaces the reviewed version's content once it is gone. */
export const EVIDENCE_GONE = "Evidence no longer available";
