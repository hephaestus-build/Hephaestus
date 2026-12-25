import type { CopySummary } from "./copy-on-the-work";

const WHAT_STAYS =
	"Emails that GitHub or GitLab already sent stay. GitHub cannot delete the text of a submitted review: Hephaestus replaces it, and the old words stay in the edit history.";

/** The second choice of a disagreement: what it does, and what it cannot undo, before the reader sends it. */
export const REMOVE_COMMENT_CHOICE = {
	label: "Also remove the comment from my work",
	description: `Hephaestus deletes the whole comment, also when it makes other points. Other people can see that it is gone. It does not come back if you take your answer back. ${WHAT_STAYS}`,
} as const;

/** What a disagreement does from a card that shows none of the words: it always removes the comments. */
export const REMOVE_COMMENTS_CONFIRMATION = {
	title: "Disagree and remove the comments?",
	description: `Hephaestus deletes every comment of this feedback on your work. Other people can see that they are gone, and they do not come back. Later reviews of this work skip their points. ${WHAT_STAYS}`,
	confirmLabel: "Disagree and remove",
} as const;

/** The choice to remove the comment, only on a card whose disagreement can remove one. */
export function removalChoice(copy: CopySummary | undefined) {
	return copy?.removable === true ? REMOVE_COMMENT_CHOICE : undefined;
}
