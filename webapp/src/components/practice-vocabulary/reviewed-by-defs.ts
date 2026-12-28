import type { ReviewedByKind } from "@/api/types.gen";

/** The reviewer setting used by the practice editor, catalog and team setup. */
export const REVIEWED_BY_LABELS: Record<ReviewedByKind, string> = {
	HEPHAESTUS: "Hephaestus",
	PEOPLE: "People",
	NOBODY: "Nobody",
};

export const REVIEWED_BY_DESCRIPTIONS: Record<ReviewedByKind, string> = {
	HEPHAESTUS:
		"An automated review reads the work and records an observation. When a source it must read cannot be captured, the review is withheld rather than guessed.",
	PEOPLE:
		"A developer, peer or mentor reviews this practice. No automated review runs, and the practice still offers its guidance.",
	NOBODY: "This practice offers guidance without automated review.",
};

export const REVIEWED_BY_ORDER = [
	"HEPHAESTUS",
	"PEOPLE",
	"NOBODY",
] as const satisfies readonly ReviewedByKind[];
