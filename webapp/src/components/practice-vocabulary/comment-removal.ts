import type { CopySummary } from "./copy-on-the-work";

/** The second choice of a disagreement: what it does, and what it cannot undo, before the reader sends it. */
export const REMOVE_COMMENT_CHOICE = {
	label: "Also remove the comment from my work",
	description:
		"Hephaestus deletes the whole comment, also when it makes other points. Other people can see that it is gone. It does not come back if you take your answer back. Emails that GitHub or GitLab already sent stay. GitHub cannot delete the text of a submitted review: Hephaestus replaces it, and the old words stay in the edit history.",
} as const;

/** The choice to remove the comment, only on a card whose disagreement can remove one. */
export function removalChoice(copy: CopySummary | undefined) {
	return copy?.removable === true ? REMOVE_COMMENT_CHOICE : undefined;
}
