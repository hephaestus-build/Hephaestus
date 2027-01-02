/**
 * The foldable sections of each record sheet. A fold is kept per sheet and section, not per record:
 * an admin who folds the Technical section of one review finds it folded on the next.
 */
const LEVEL_FOLDS = {
	review: ["what", "state", "practices", "calls", "files", "technical"],
	check: ["what", "state", "details", "technical"],
	problem: ["what", "why", "evidence", "next-step"],
	feedback: ["what", "state", "says", "will-send", "answer", "based-on", "checks", "technical"],
	practice: ["what", "state", "technical"],
	work: ["what", "reviews", "state", "technical"],
} as const;

type FoldingLevel = keyof typeof LEVEL_FOLDS;

/** The key a sheet's section keeps its fold under: "review-level:practices". */
export function levelFoldKey<Level extends FoldingLevel>(
	level: Level,
	section: (typeof LEVEL_FOLDS)[Level][number],
): string {
	return `${level}-level:${section}`;
}
