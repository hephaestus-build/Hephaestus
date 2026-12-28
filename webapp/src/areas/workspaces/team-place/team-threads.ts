import type { ReviewLive } from "@/api/types.gen";
import { isolated } from "@/lib/isolate-text";

interface TeamReview {
	reviewId: string;
	versionNumber: number;
	sealedAt: Date;
}

/**
 * A review of the team's work, with its review discussion: one discussion for each review, from its seal.
 * January has no other thread. The reviewed version's title is version content, so a review whose content is
 * `UNAVAILABLE` has none. `UNAVAILABLE` does not say why: telling other members that a version was erased would tell
 * them that a person erased their data.
 */
export type TeamThreadData =
	| {
			reviewId: string;
			versionNumber: number;
			contentState: "OPEN";
			createdAt: Date;
			itemTitle?: string;
			status: string;
			live?: ReviewLive;
	  }
	| (TeamReview & { contentState: "SHOWN"; itemTitle?: string })
	| (TeamReview & { contentState: "UNAVAILABLE" });

/** A review that ended without a seal has no discussion or list entry. Its link still opens. */
export type SelectedTeamReview =
	| TeamThreadData
	| { contentState: "ENDED"; reviewId: string; versionNumber: number };

/**
 * The review's name, such as "Journey map, version 2", "Submitted work, version 2" for work without a title, or only its
 * version once the title is gone.
 */
export function threadTitle(thread: SelectedTeamReview): string {
	if (thread.contentState === "UNAVAILABLE" || thread.contentState === "ENDED") {
		return `Version ${thread.versionNumber}`;
	}
	const { itemTitle } = thread;
	return `${itemTitle === undefined ? "Submitted work" : isolated(itemTitle)}, version ${thread.versionNumber}`;
}

/** The line that replaces the reviewed version's content once it is gone. */
export const EVIDENCE_GONE = "Evidence no longer available";

export function newestFirst(a: TeamThreadData, b: TeamThreadData) {
	if (a.contentState === "OPEN") {
		return b.contentState === "OPEN" ? b.createdAt.getTime() - a.createdAt.getTime() : -1;
	}
	return b.contentState === "OPEN" ? 1 : b.sealedAt.getTime() - a.sealedAt.getTime();
}
