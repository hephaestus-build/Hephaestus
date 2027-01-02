import type { ComponentProps } from "react";

import { CheckFeedbackList } from "@/areas/reviews/runs/admin/CheckFeedbackList";
import type { CheckLevel } from "@/areas/reviews/runs/admin/CheckLevel";
import { FeedbackCountLinks } from "@/areas/reviews/runs/admin/FeedbackCountLinks";
import { PracticeFeedback } from "@/areas/reviews/runs/admin/PracticeFeedback";
import type { ReviewLevel } from "@/areas/reviews/runs/admin/ReviewLevel";

/** The feedback in the sheet of a review, as the route draws it. */
export const reviewFeedback = {
	renderPracticeFeedback: (check) => <PracticeFeedback {...check} />,
	renderFeedbackCounts: (review) => <FeedbackCountLinks workspaceSlug="demo" review={review} />,
} satisfies Pick<
	ComponentProps<typeof ReviewLevel>,
	"renderPracticeFeedback" | "renderFeedbackCounts"
>;

/** The feedback in the sheet of a check, as the route draws it. */
export const checkFeedback = {
	renderFeedback: (feedback) => <CheckFeedbackList feedback={feedback} />,
} satisfies Pick<ComponentProps<typeof CheckLevel>, "renderFeedback">;
