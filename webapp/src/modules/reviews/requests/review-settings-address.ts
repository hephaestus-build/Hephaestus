// Section ids are URL contracts used by bookmarks and deep links.
export const REVIEW_SECTION_IDS = ["automated-review", "past-work"] as const;

export type ReviewSectionId = (typeof REVIEW_SECTION_IDS)[number];

export const DEFAULT_REVIEW_SECTION: ReviewSectionId = "automated-review";
