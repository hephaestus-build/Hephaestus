import type { ReviewDetail } from "@/api/types.gen";

import type { ReviewCallsProps } from "./ReviewCalls";
import { useReviewCallDetail } from "./use-review-call-detail";

/** What the calls of one review show. Opening a call reads what it asked and what came back. */
export function useReviewCalls(
	address: { workspaceSlug: string; reviewId: string },
	review: ReviewDetail | undefined,
	state: ReviewCallsProps["state"],
): Pick<ReviewCallsProps, "state" | "detail" | "names"> {
	const detail = useReviewCallDetail(
		address,
		review?.contentState === "SHOWN" &&
			review.audience !== "PERSONAL" &&
			state.status === "ready" &&
			state.journal.contentState === "SHOWN"
			? state.journal.calls
			: undefined,
	);
	return {
		state,
		detail,
		names: {
			people: {},
			practices: Object.fromEntries(
				review?.practices.map(({ practiceSlug, practiceName }) => [practiceSlug, practiceName]) ??
					[],
			),
		},
	};
}
