import { MessageSquareTextIcon } from "lucide-react";

import type { ReactElement, ReactNode } from "react";

import type { ItemRef } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PageHeader } from "@/components/layout/PageHeader";
import { itemKindLabel, itemKindNoun, itemName } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

export interface ItemFeedbackPageProps {
	/** The work the feedback is on: absent while its reviews load, or when none can be read. */
	item?: ItemRef;
	/**
	 * Whether the page says how to answer the feedback: only where the reader may respond and the
	 * reviews hold feedback to answer.
	 */
	answerable: boolean;
	/**
	 * The reviews of the work, with the reader's feedback and its response controls, as the route
	 * draws them. They carry their own loading, empty and error states.
	 */
	reviews: ReactNode;
	/**
	 * The way to all of the reader's feedback, for a reader who arrives from a comment on the work;
	 * absent where the workspace has no Practice profile.
	 */
	profileLink?: ReactElement;
}

/** What the reviews say when the reader has no feedback on the work. */
export const NO_ITEM_FEEDBACK = {
	title: "You have no feedback on this work",
	description:
		"Feedback on a piece of work goes to its author, so only they can answer it here. If this is your work, its observations can be hidden when access to their sources cannot be verified.",
};

const RESPONSE_GUIDE =
	"Mark feedback addressed or not applicable, or disagree. Only you see your answers and notes. A card on your Practice profile closes when you disagree with it, until you take your answer back. While your disagreement stands, later private feedback does not raise the same point again. If you answered a comment on the work, a later comment on the work does not raise it either. A conversation raises it only when you ask about it.";

/**
 * "Your feedback on pull request #16", so a reader who arrives from a comment on the work can tell
 * it is the right one. A document or conversation has no number, so it is "this document".
 */
function feedbackTitle(item: ItemRef | undefined): string {
	if (item === undefined) {
		return "Your feedback on this work";
	}
	const noun = itemKindNoun(item.kind, 1, item.provider);
	const numbered = itemName(item) !== itemKindLabel(item.kind, 1, item.provider);
	return numbered ? `Your feedback on ${noun} ${item.label}` : `Your feedback on this ${noun}`;
}

export function ItemFeedbackPage({
	item,
	answerable,
	reviews,
	profileLink,
}: ItemFeedbackPageProps) {
	const name = item && (hasText(item.title) ? item.title : item.label);
	return (
		<div className="flex max-w-4xl min-w-0 flex-col gap-6">
			<div className="space-y-2">
				<PageHeader
					icon={<MessageSquareTextIcon />}
					title={feedbackTitle(item)}
					// Read-only, the page offers no responses, so it does not describe them.
					description={answerable ? RESPONSE_GUIDE : undefined}
					actions={profileLink}
				/>
				{item !== undefined && hasText(name) && (
					<p className="ps-9 text-sm font-medium break-words">
						{hasText(item.url) ? (
							<InlineLink href={item.url} external>
								{name}
							</InlineLink>
						) : (
							name
						)}
					</p>
				)}
			</div>
			{reviews}
		</div>
	);
}
