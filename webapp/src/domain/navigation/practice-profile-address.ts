import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";

/**
 * The levels the practice profile can open over the page, outermost first: a practice group, a
 * practice over its group, and one list — every practice group — that a group opened from a row
 * stacks on, so the list is what a dismissal returns to. The schema keeps every entry of these
 * kinds and drops the rest. A practice may open with no group beneath it — one the workspace files
 * in no group, or a hand-typed URL — and its path then names no group.
 *
 * The other pair is the reviews of the reader's work and one review over it; a review opened from
 * a shared link has no list beneath it.
 */
export const PRACTICE_PROFILE_LEVEL_KINDS = [
	"practice-group",
	"practice",
	"practice-groups",
	"reviews",
	"review",
] as const;

export type PracticeProfileDetailLevelKind = (typeof PRACTICE_PROFILE_LEVEL_KINDS)[number];

/** The read-only detail level for one practice group's standing. */
export function practiceGroupLevel(
	groupSlug: string,
): DetailStackEntry<PracticeProfileDetailLevelKind> {
	return { kind: "practice-group", id: groupSlug };
}

/** The read-only detail level for one practice, stacked on its group's level. */
export function practiceLevel(
	practiceSlug: string,
): DetailStackEntry<PracticeProfileDetailLevelKind> {
	return { kind: "practice", id: practiceSlug };
}

/**
 * The id of the open level of one kind, or `undefined` while no level of that kind is open. The
 * stack is read by kind rather than by depth: the group sits one deeper when the "All practice
 * groups" level is under it, and a practice may open with no group at all.
 */
export function openLevelId(
	stack: DetailStackEntry<PracticeProfileDetailLevelKind>[],
	kind: PracticeProfileDetailLevelKind,
): string | undefined {
	return stack.find((entry) => entry.kind === kind)?.id;
}

export const REVIEWS_OF_YOUR_WORK = "Reviews of your work";

export const REVIEWS_LEVEL: DetailStackEntry<PracticeProfileDetailLevelKind> = {
	kind: "reviews",
	id: "all",
};

export function reviewLevel(reviewId: string): DetailStackEntry<PracticeProfileDetailLevelKind> {
	return { kind: "review", id: reviewId };
}

/**
 * The "All practice groups" table as a level; there is one, so the id names the list rather than a
 * row.
 */
export const ALL_PRACTICE_GROUPS_LEVEL: DetailStackEntry<PracticeProfileDetailLevelKind> = {
	kind: "practice-groups",
	id: "all",
};
