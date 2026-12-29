import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";

/** The levels Practice setup can render. Anything else in the URL is dropped by the schema. */
export const PRACTICE_SETUP_LEVEL_KINDS = [
	"catalog-group",
	"catalog-practice",
	"practice",
	"practice-edit",
	"practice-new",
] as const;

export type PracticeSetupLevelKind = (typeof PRACTICE_SETUP_LEVEL_KINDS)[number];

/** A stack id is always a slug; a practice that does not exist yet has none, so it is a draft. */
const NEW_PRACTICE_ID = "draft";

/** A workspace practice, read-only: what a link from elsewhere in the console opens. */
export function practiceSetupLevel(practiceSlug: string): DetailStackEntry<PracticeSetupLevelKind> {
	return { kind: "practice", id: practiceSlug };
}

/** The editor level for `practiceSlug`, or for a practice about to be written. */
export function practiceFormLevel(practiceSlug?: string): DetailStackEntry<PracticeSetupLevelKind> {
	return practiceSlug === undefined
		? { kind: "practice-new", id: NEW_PRACTICE_ID }
		: { kind: "practice-edit", id: practiceSlug };
}

// Section ids are URL contracts used by bookmarks and deep links.
export const REVIEW_SECTION_IDS = ["feedback-mode", "automated-review", "past-work"] as const;

export type ReviewSectionId = (typeof REVIEW_SECTION_IDS)[number];

export const DEFAULT_REVIEW_SECTION: ReviewSectionId = "feedback-mode";
