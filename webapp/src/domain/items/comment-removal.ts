import { guidanceFor } from "@/domain/integrations/guidance";

const WHAT_STAYS = `Sent emails remain. ${guidanceFor("commentRemoval")}`;

const confirmLabel = "Disagree and remove";

export const REMOVE_COMMENT_CHOICE = {
	confirmLabel,
	label: "Remove all comments about this feedback",
	description: `This removes each whole comment, including other points. Others can see the removal. You cannot undo this. ${WHAT_STAYS}`,
} as const;

export const REMOVE_COMMENTS_CONFIRMATION = {
	title: "Disagree and remove the comments?",
	description: `This permanently removes all comments for this feedback. Others can see the removal. Everyone who can open the work behind this feedback sees that you disagreed. ${WHAT_STAYS}`,
	confirmLabel,
} as const;

/** The choice to remove the comment, only on a card whose disagreement can remove one. */
export function removalChoice(comment: { removable: boolean } | undefined) {
	return comment?.removable === true ? REMOVE_COMMENT_CHOICE : undefined;
}
