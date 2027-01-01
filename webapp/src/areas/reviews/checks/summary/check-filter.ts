import type { CheckDetail, CheckList } from "@/api/types.gen";
import type { ReviewEntry } from "@/areas/reviews/checks/history/reviews";
import type { Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { refText } from "@/integrations/items/ladder";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import type { ReviewTimeframe } from "./practice-profile-search";

/**
 * The filter over a practice's checks, on the practice level's Checks tab. Every part
 * lives in the route's search, so a link can set it and Back restores it.
 *
 * - `query`: free text, matched without case against the check's words, its work (the label
 *   such as "#15", the title and the repository or channel) and the summaries of its problems.
 * - `outcome`: the outcomes kept, any of them.
 * - `checkId`: the one check a link asked for, such as a review's "Open check".
 *   It narrows nothing by itself; the link sets `workId` and `query` to the check's work
 *   beside it, so the tab shows that work's checks of this practice with the asked one among
 *   them.
 * - `workId`: the work a link narrowed to, by its id. While it is set it stands in for `query`, which
 *   then only names the work in the search field: "#15" is matched as that one work, never as text
 *   that "#150" or another repository's "#15" also contains.
 */
export interface CheckFilter {
	query?: string;
	outcome?: Outcome[];
	/** How far back the history reaches, read by the server; absent is every check. */
	since?: ReviewTimeframe;
	checkId?: string;
	workId?: string;
}

export function hasCheckFilter(filter: CheckFilter): boolean {
	return (
		hasText(filter.query?.trim()) ||
		filter.outcome !== undefined ||
		filter.since !== undefined ||
		hasText(filter.workId)
	);
}

/**
 * Whether the Checks tab's own filters narrow it: search, work or outcome. The timeframe is
 * the practice level's, with its own control in the tab row, so it is not one of them.
 */
export function hasOwnCheckFilter(filter: CheckFilter): boolean {
	return hasText(filter.query?.trim()) || filter.outcome !== undefined || hasText(filter.workId);
}

/**
 * The filter a link to one check sets: its work, by id and by its label for the search field,
 * and the check itself.
 */
export function checkLinkFilter(
	result: Pick<CheckList, "id" | "item">,
): Required<Pick<CheckFilter, "query" | "checkId" | "workId">> {
	return {
		query: refText(result.item.reference, "short"),
		checkId: result.id,
		workId: result.item.id,
	};
}

/**
 * A change the reader makes to the text, the outcome or the timeframe. A change to the text or the
 * outcome lets go of the check a link asked for: the reader is now browsing, and an id they
 * cannot see must not keep a row open or hold one the filter no longer matches. A change to the
 * timeframe keeps the selection open while the server reads a different range.
 */
export function changedCheckFilter(
	filter: CheckFilter,
	change: Pick<CheckFilter, "query" | "outcome" | "since">,
): CheckFilter {
	// The search field showed the work's label; a change to it is the reader's own text, and the work
	// the link narrowed to lets go with it.
	return {
		...filter,
		...change,
		checkId: "query" in change || "outcome" in change ? undefined : filter.checkId,
		workId: "query" in change && change.query !== filter.query ? undefined : filter.workId,
	};
}

function textOf(result: CheckList): string {
	return [
		result.summary,
		refText(result.item.reference, "short"),
		refText(result.item.reference, "placed"),
		...result.problems.map((problem) => problem.summary),
	]
		.filter(hasText)
		.join("\n")
		.toLowerCase();
}

export function matchesCheck(result: CheckList, filter: CheckFilter): boolean {
	if (filter.outcome !== undefined && !filter.outcome.includes(result.outcome)) {
		return false;
	}
	if (hasText(filter.workId)) {
		return result.item.id === filter.workId;
	}
	const needle = filter.query?.trim().toLowerCase() ?? "";
	return needle === "" || textOf(result).includes(needle);
}

/** The reviews narrowed to the checks the filter keeps; a review left with none drops out. */
export function filterChecks<TEntry extends ReviewEntry>(
	reviews: readonly TEntry[],
	filter: CheckFilter,
): TEntry[] {
	if (!hasCheckFilter(filter)) {
		return [...reviews];
	}
	return reviews
		.map((review) => ({
			...review,
			checks: review.checks.filter((result) => matchesCheck(result, filter)),
		}))
		.filter((review) => review.checks.length > 0);
}

export function carriesCheck(reviews: readonly ReviewEntry[], id: string): boolean {
	return reviews.some((review) => review.checks.some((result) => result.id === id));
}

/**
 * The check a link asked for, read on its own: the feed loads reviews a page at a time, so
 * the asked one may sit on a page not loaded yet. `elsewhere` is a check of another
 * practice, which this level never shows under its own name.
 */
export type SelectedCheckState = PanelState<{ result: CheckList }> | { status: "elsewhere" };

/**
 * A check read on its own, as the feed lists it. The detail read still sends null for a
 * missing value; the listed result leaves it out.
 */
export function listedResultOf(detail: CheckDetail): CheckList {
	return {
		...detail,
		acceptedAt: detail.acceptedAt ?? undefined,
		capturedAt: detail.capturedAt ?? undefined,
		markedIncorrectAt: detail.markedIncorrectAt ?? undefined,
		unverifiableReason: detail.unverifiableReason ?? undefined,
		severity: detail.severity ?? undefined,
		summary: detail.summary ?? undefined,
	};
}

/**
 * The asked check as a review entry of its own, for the history while its review's page is
 * not loaded. It carries what a history row shows: the work, the time and the one check. The
 * time is when the check was recorded, which is within its review.
 */
export function asReviewEntry(result: CheckList): ReviewEntry {
	return {
		review: { id: result.reviewId, createdAt: result.recordedAt, item: result.item },
		checks: [result],
		feedback: [],
	};
}

/**
 * The history the tab shows: the loaded reviews the filter keeps and, while its page is not
 * loaded, the check a link asked for, in its place by time. Never the asked check twice.
 */
export function shownChecks(
	reviews: readonly ReviewEntry[],
	filter: CheckFilter,
	selected: CheckList | undefined,
): ReviewEntry[] {
	const shown = filterChecks(reviews, filter);
	// The asked check obeys the same filter as the loaded ones, so a page loading never
	// makes it appear or vanish.
	if (
		selected === undefined ||
		carriesCheck(reviews, selected.id) ||
		!matchesCheck(selected, filter)
	) {
		return shown;
	}
	const entry = asReviewEntry(selected);
	const at = entry.review.createdAt.getTime();
	const index = shown.findIndex((review) => review.review.createdAt.getTime() < at);
	return index === -1
		? [...shown, entry]
		: [...shown.slice(0, index), entry, ...shown.slice(index)];
}

/**
 * Which check opens on arrival, the one rule for the tab, so it can be read in one place:
 *
 * 1. A link asked for one check: that one opens, and no other, even while it still loads.
 * 2. Otherwise the newest shown check opens, filtered or not, and no other: it is the one the
 *    reader came for, and the rest are its history.
 *
 * Every other row waits for a press. When the rule's target changes, as a filter or a link moves
 * it, the rows whose answer changed start again from the rule (`ReviewCard` keys each row by it).
 */
export function openOnArrival(
	shown: readonly ReviewEntry[],
	checkId: string | undefined,
): string | undefined {
	if (checkId !== undefined) {
		return checkId;
	}
	return shown[0]?.checks[0]?.id;
}
