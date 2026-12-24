import type { ItemRef, ReviewStatus, ScanCounts } from "@/api/types.gen";
import { NOT_REVIEWED_SENTENCE } from "@/areas/reviews/vocabulary/scan-entry-defs";
import {
	isActiveReview,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { itemName } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

/** Where a repository review stands: still going, through every file, or stopped before it was. */
export type ReportProgress = "active" | "complete" | "stopped";

export function reportProgress(status: ReviewStatus): ReportProgress {
	if (isActiveReview(status)) {
		return "active";
	}
	return status === "COMPLETE" ? "complete" : "stopped";
}

/** A stopped review that counted no practice and file pair. Its zeros would read as a clean result. */
export function countedNothing(status: ReviewStatus, counts: ScanCounts): boolean {
	const { reviewed, withheld, notReviewed } = counts;
	return reportProgress(status) === "stopped" && reviewed + withheld + notReviewed === 0;
}

export function repositoryName(repository: Pick<ItemRef, "kind" | "provider" | "label">): string {
	return hasText(repository.label) ? repository.label : itemName(repository);
}

export function shortVersion(version: string): string {
	return /^[0-9a-f]{12,}$/iu.test(version) ? version.slice(0, 7) : version;
}

export function ofTotal(count: number, total: number | undefined): string {
	return total === undefined ? String(count) : `${count} of ${total}`;
}

const WITHHELD_FALLBACK = "Withheld for a recorded reason that this page cannot describe yet.";

// Unknown reason codes must not become UI copy; use the generic explanation.
export function knownReasonSentence(code: string | null): string | undefined {
	return reviewReasonSentence(code);
}

export function withheldSentence(code: string | null): string {
	return knownReasonSentence(code) ?? WITHHELD_FALLBACK;
}

export function notReviewedSentence(code: string | null): string {
	const known = knownReasonSentence(code);
	return known === undefined ? NOT_REVIEWED_SENTENCE : `${NOT_REVIEWED_SENTENCE} ${known}`;
}
