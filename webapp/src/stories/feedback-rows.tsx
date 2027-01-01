import type { OwnFeedbackRef } from "@/api/types.gen";
import {
	type CheckFeedbackLinks,
	CheckFeedback,
} from "@/areas/mentoring/conversations/feedback/CheckFeedback";
import { NO_ITEM_FEEDBACK } from "@/areas/mentoring/conversations/feedback/ItemFeedback";
import { OwnFeedbackList } from "@/areas/mentoring/conversations/feedback/OwnFeedbackList";
import { ReviewFeed } from "@/areas/reviews/checks/history/ReviewFeed";
import type { ReviewFeedState } from "@/areas/reviews/checks/history/reviews";
import type { FeedbackResponseControls } from "@/components/practice-vocabulary/feedback-response";

import { useStoryFeedbackResponses } from "./feedback-ratings";

/**
 * The reader's feedback under a review's checks, as the item feedback route draws it: with
 * response controls when `responses` is given.
 */
export function ownFeedbackRows(responses?: FeedbackResponseControls) {
	return function renderFeedback(feedback: OwnFeedbackRef[]) {
		return <OwnFeedbackList feedback={feedback} responses={responses} />;
	};
}

/** The feedback an open check gave, as the practice profile route draws it. */
export function checkFeedbackRows(links?: CheckFeedbackLinks) {
	return function renderFeedback(feedback: OwnFeedbackRef[]) {
		return <CheckFeedback feedback={feedback} links={links} />;
	};
}

/**
 * The reviews of one work as the item feedback route draws them into its page, with response
 * controls held in story state when `answerable`.
 */
export function ItemReviewsExample({
	feed,
	answerable = false,
}: {
	feed: ReviewFeedState;
	answerable?: boolean;
}) {
	const responses = useStoryFeedbackResponses();
	return (
		<ReviewFeed
			feed={feed}
			renderFeedback={ownFeedbackRows(answerable ? responses : undefined)}
			skeletonRows={2}
			emptyTitle={NO_ITEM_FEEDBACK.title}
			emptyDescription={NO_ITEM_FEEDBACK.description}
		/>
	);
}
