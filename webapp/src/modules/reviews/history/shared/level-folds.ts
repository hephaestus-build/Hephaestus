/**
 * The foldable sections of each record sheet. A fold is kept per sheet and section, not per record:
 * an admin who folds the Technical section of one review finds it folded on the next.
 */
const LEVEL_FOLDS = {
	review: ["answers", "what", "state", "calls", "technical"],
	feedback: ["what", "state", "says", "will-send", "answer", "based-on", "checks", "technical"],
	work: ["what", "reviews", "state", "technical"],
} as const;

type FoldingLevel = keyof typeof LEVEL_FOLDS;

/** The key a sheet's section keeps its fold under: "review-level:answers". */
export function levelFoldKey<Level extends FoldingLevel>(
	level: Level,
	section: (typeof LEVEL_FOLDS)[Level][number],
): string {
	return `${level}-level:${section}`;
}
