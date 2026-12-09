import { MessageSquareTextIcon } from "lucide-react";

import type { ReactElement } from "react";

import type { ItemRef } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PageHeader } from "@/components/layout/PageHeader";
import { itemKindLabel, itemKindNoun, itemName } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

import { ReviewFeed } from "./ReviewFeed";
import type { FeedbackResponseControls, ReviewFeedState } from "./reviews";

export interface ItemFeedbackPageProps {
	feed: ReviewFeedState;
	headingId?: string;
	/** The reader's response to each piece of feedback; absent where they may not respond. */
	responses?: FeedbackResponseControls;
	/**
	 * The way to all of the reader's feedback, for a reader who arrives from a comment on the work;
	 * absent where the workspace has no Practice profile.
	 */
	profileLink?: ReactElement;
}

const RESPONSE_GUIDE =
	"Mark feedback addressed or not applicable, or disagree. Only you see your answers and notes. While your disagreement stands, later private feedback does not raise the same point again. If you answered a comment on the work, a later comment on the work does not raise it either.";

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
	feed,
	headingId,
	responses,
	profileLink,
}: ItemFeedbackPageProps) {
	// Every review here is of the one item the page is for.
	const item = feed.status === "ready" ? feed.reviews[0]?.review.item : undefined;
	// Anyone who can see a comment can follow its link, so the reader here may not be the author.
	const nothingToAnswer = feed.status === "ready" && feed.reviews.length === 0;
	const name = item && (hasText(item.title) ? item.title : item.label);
	return (
		<div className="flex max-w-4xl min-w-0 flex-col gap-6">
			<div className="space-y-2">
				<PageHeader
					headingId={headingId}
					icon={<MessageSquareTextIcon />}
					title={feedbackTitle(item)}
					// Read-only, the page offers no responses, so it does not describe them.
					description={responses === undefined || nothingToAnswer ? undefined : RESPONSE_GUIDE}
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
			<ReviewFeed
				feed={feed}
				responses={responses}
				skeletonRows={2}
				emptyTitle="You have no feedback on this work"
				emptyDescription="Feedback on a piece of work goes to its author, so only they can answer it here. If this is your work, its observations can be hidden when access to their sources cannot be verified."
			/>
		</div>
	);
}
