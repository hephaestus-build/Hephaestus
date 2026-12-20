import { isolated } from "@/lib/isolate-text";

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
	| (TeamReview & { contentState: "SHOWN"; itemTitle?: string })
	| (TeamReview & { contentState: "UNAVAILABLE" });

/**
 * The review's name, such as "Journey map, version 2", "Submitted work, version 2" for work without a title, or only its
 * version once the title is gone.
 */
export function threadTitle(thread: TeamThreadData): string {
	if (thread.contentState !== "SHOWN") {
		return `Version ${thread.versionNumber}`;
	}
	const { itemTitle } = thread;
	return `${itemTitle === undefined ? "Submitted work" : isolated(itemTitle)}, version ${thread.versionNumber}`;
}

/** The line that replaces the reviewed version's content once it is gone. */
export const EVIDENCE_GONE = "Evidence no longer available";
