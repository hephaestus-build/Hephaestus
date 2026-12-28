import type { OwnFeedbackRef } from "@/api/types.gen";
import {
	type ObservationFeedbackLinks,
	ObservationFeedback,
} from "@/areas/mentor/feedback/ObservationFeedback";
import { OwnFeedbackList } from "@/areas/mentor/feedback/OwnFeedbackList";
import type { FeedbackResponseControls } from "@/components/practice-vocabulary/feedback-response";

/**
 * The reader's feedback under a review's observations, as the item feedback route draws it: with
 * response controls when `responses` is given.
 */
export function ownFeedbackRows(responses?: FeedbackResponseControls) {
	return function renderFeedback(feedback: OwnFeedbackRef[]) {
		return <OwnFeedbackList feedback={feedback} responses={responses} />;
	};
}

/** The feedback an open observation gave, as the practice profile route draws it. */
export function observationFeedbackRows(links?: ObservationFeedbackLinks) {
	return function renderFeedback(feedback: OwnFeedbackRef[]) {
		return <ObservationFeedback feedback={feedback} links={links} />;
	};
}
