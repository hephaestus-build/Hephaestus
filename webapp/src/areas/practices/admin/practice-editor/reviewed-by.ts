import type {
	PracticeDefinition,
	PracticeDefinitionInput,
	ReviewedBy,
	ReviewedByKind,
	ReviewedByInput,
	ReviewLimitInput,
} from "@/api/types.gen";
import { hasText } from "@/lib/text";

export const MAX_REASON_LENGTH = 500;

export const PEOPLE_REASON_HINT =
	"Describe what a person can see that’s missing from the captured work.";

/** Who reviews every practice of a bulk change. People need one reason, which every practice records. */
export type BulkReviewer = { by: "HEPHAESTUS" | "NOBODY" } | { by: "PEOPLE"; reason: string };

/**
 * The definition with only its reviewer changed, sent with the current source contract, as the editor sends it. The
 * server keeps the pin of the current version while the sources stay the same. The definition keeps the review limits,
 * reads and scan, so choosing Hephaestus again restores how it was reviewed.
 */
export function withReviewer(
	definition: PracticeDefinition,
	reviewer: BulkReviewer,
	sourceContract: string,
): PracticeDefinitionInput {
	return {
		...definition,
		reads: { ...definition.reads, contract: sourceContract },
		reviewedBy: {
			by: reviewer.by,
			humanReason: reviewer.by === "PEOPLE" ? { description: reviewer.reason.trim() } : null,
			limits: definition.reviewedBy.limits,
		},
	};
}

/** Keep the reason and limits across draft choices. A save drops the reason unless people review the practice. */
export interface ReviewedByDraft {
	by: ReviewedByKind;
	humanReason: ReviewLimitInput;
	limits: (ReviewLimitInput & { rowId: string })[];
}

export function reviewedByDraftOf(reviewedBy: ReviewedBy): ReviewedByDraft {
	return {
		by: reviewedBy.by,
		humanReason: reviewedBy.humanReason ?? { description: "" },
		limits: reviewedBy.limits.map((limit, index) => ({ ...limit, rowId: String(index) })),
	};
}

export function reviewedByOf(draft: ReviewedByDraft): ReviewedByInput {
	return {
		by: draft.by,
		humanReason: draft.by === "PEOPLE" ? draft.humanReason : null,
		limits: draft.limits.map(({ rowId: _rowId, ...limit }) => limit),
	};
}

export const HUMAN_REASON_FIELD_ID = "practice-human-reason";
export const REVIEWED_BY_FIELD_ID = "practice-reviewed-by";

export function reviewerFieldId(by: ReviewedByKind) {
	return `${REVIEWED_BY_FIELD_ID}-${by}`;
}

export function limitFieldId(index: number): string {
	return `practice-limit-description-${index}`;
}

export interface ReviewedByProblem {
	message: string;
	focusId: string;
}

export function reviewedByProblem(draft: ReviewedByDraft): ReviewedByProblem | undefined {
	if (draft.by === "PEOPLE") {
		const reason = draft.humanReason.description;
		if (!hasText(reason.trim()) || reason.length > MAX_REASON_LENGTH) {
			return {
				message: "Say why people review this practice, in at most 500 characters.",
				focusId: HUMAN_REASON_FIELD_ID,
			};
		}
	}
	// The limits are kept under every reviewer, so they are checked under every reviewer. Only Hephaestus shows
	// their editor; under another reviewer the problem points at the choice that shows it again.
	const kept = draft.by !== "HEPHAESTUS";
	const invalid = draft.limits.findIndex(
		(limit) => !hasText(limit.description.trim()) || limit.description.length > MAX_REASON_LENGTH,
	);
	if (invalid !== -1) {
		return kept
			? {
					message:
						"A kept review limit needs a description. Choose Hephaestus to edit or remove it.",
					focusId: reviewerFieldId(draft.by),
				}
			: {
					message: "Each limit needs a description of 1–500 characters.",
					focusId: limitFieldId(invalid),
				};
	}
	return new Set(draft.limits.map((limit) => limit.description.trim())).size === draft.limits.length
		? undefined
		: {
				message: kept
					? "Two saved review limits are identical. Select Hephaestus to edit them."
					: "Describe each limit once.",
				focusId: reviewerFieldId(draft.by),
			};
}
