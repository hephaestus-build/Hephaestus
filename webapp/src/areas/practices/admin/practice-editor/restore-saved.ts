import { type AppliesWhenDraft, clauseKind, clauseText } from "./applies-when";
import type { PracticeDefinitionDraft } from "./practice-definition-draft";
import type { ReviewedByDraft } from "./reviewed-by";

type Shown = (text: string) => string;

/** A one-line input shows no line break, and gives none back. */
const inInput: Shown = (text) => text.replaceAll(/[\r\n]/gu, "");
/** A text area gives every line break back as a line feed. */
const inTextArea: Shown = (text) => text.replaceAll(/\r\n?/gu, "\n");

function restoreText(text: string, saved: string, shown: Shown): string {
	return shown(text) === shown(saved) ? saved : text;
}

function sameLimit(left: { description: string }, right: { description: string }): boolean {
	return inInput(left.description) === inInput(right.description);
}

function restoreReviewedBy(draft: ReviewedByDraft, saved: ReviewedByDraft): ReviewedByDraft {
	return {
		...draft,
		humanReason: sameLimit(draft.humanReason, saved.humanReason)
			? saved.humanReason
			: draft.humanReason,
		// A typed limit has no code, so any saved limit that shows the same gives it one back.
		limits: draft.limits.map(
			(limit) =>
				saved.limits.find(
					(entry) =>
						(limit.code === undefined || limit.code === entry.code) && sameLimit(entry, limit),
				) ?? limit,
		),
	};
}

function restoreAppliesWhen(draft: AppliesWhenDraft, saved: AppliesWhenDraft): AppliesWhenDraft {
	return {
		clauses: draft.clauses.map(
			(clause) =>
				saved.clauses.find(
					(entry) =>
						clauseKind(entry) === clauseKind(clause) &&
						inTextArea(clauseText(entry)) === inTextArea(clauseText(clause)),
				) ?? clause,
		),
		otherwise: restoreText(draft.otherwise, saved.otherwise, inInput),
	};
}

/**
 * The draft as its fields show it, to start the form from: a field asks for that value, and UI SDK
 * warns in development when the form keeps another. {@link restoreSaved} gives the saved text back.
 */
export function asShown(draft: PracticeDefinitionDraft): PracticeDefinitionDraft {
	const { reviewedBy } = draft;
	return {
		...draft,
		name: inInput(draft.name),
		appliesWhen: { ...draft.appliesWhen, otherwise: inInput(draft.appliesWhen.otherwise) },
		reviewedBy: {
			...reviewedBy,
			humanReason: {
				...reviewedBy.humanReason,
				description: inInput(reviewedBy.humanReason.description),
			},
			limits: reviewedBy.limits.map((limit) => ({
				...limit,
				description: inInput(limit.description),
			})),
		},
		criteria: inTextArea(draft.criteria),
		script: inTextArea(draft.script),
		whyItMatters: inTextArea(draft.whyItMatters),
		whatGoodLooksLike: inTextArea(draft.whatGoodLooksLike),
		goingWell: inTextArea(draft.goingWell),
		visual: { svg: inTextArea(draft.visual.svg), alt: inTextArea(draft.visual.alt) },
		guide: { ...draft.guide, markdown: inTextArea(draft.guide.markdown) },
	};
}

/**
 * The draft, with the saved value in each field that shows the same as the saved one. A control cannot show all of a
 * stored value, such as the code of a review limit or a line break at its end. Without this, a change that
 * is undone would still save a different definition and make earlier results old.
 */
export function restoreSaved(
	draft: PracticeDefinitionDraft,
	saved: PracticeDefinitionDraft,
): PracticeDefinitionDraft {
	const area = (
		field: "criteria" | "script" | "whyItMatters" | "whatGoodLooksLike" | "goingWell",
	) => restoreText(draft[field], saved[field], inTextArea);
	return {
		...draft,
		name: restoreText(draft.name, saved.name, inInput),
		appliesWhen: restoreAppliesWhen(draft.appliesWhen, saved.appliesWhen),
		reviewedBy: restoreReviewedBy(draft.reviewedBy, saved.reviewedBy),
		criteria: area("criteria"),
		script: area("script"),
		whyItMatters: area("whyItMatters"),
		whatGoodLooksLike: area("whatGoodLooksLike"),
		goingWell: area("goingWell"),
		visual: {
			svg: restoreText(draft.visual.svg, saved.visual.svg, inTextArea),
			alt: restoreText(draft.visual.alt, saved.visual.alt, inTextArea),
		},
		guide: {
			...draft.guide,
			markdown: restoreText(draft.guide.markdown, saved.guide.markdown, inTextArea),
		},
	};
}
