import type { ReviewRequestOutcome } from "@/api/types.gen";
import type { AcceptedReviewRequest } from "@/areas/reviews/hooks/use-request-practice-review";
import { RefusalFixLink } from "@/areas/reviews/practice-trace/RefusalFixLink";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { AlertRegion } from "@/components/ui/alert";

import { reviewLevel } from "./review-levels";

/**
 * The answer to the last ask: why it started nothing, or the way to the review it created. That
 * review opens in the asking level's place only when the reader follows the link, so Back returns
 * to the record they asked from, still as it was.
 */
export function RequestOutcome({
	workspaceSlug,
	refusal,
	accepted,
}: {
	workspaceSlug: string;
	refusal: ReviewRequestOutcome | undefined;
	/** Each level is keyed by its record and asks with its own hook, so its answer is about its work. */
	accepted: AcceptedReviewRequest | undefined;
}) {
	return (
		<>
			<AlertRegion>
				{refusal !== undefined && (
					<TraceRefusalAlert
						refusal={refusal}
						fix={
							refusal.reason !== undefined && (
								<RefusalFixLink workspaceSlug={workspaceSlug} reason={refusal.reason} />
							)
						}
					/>
				)}
			</AlertRegion>
			{refusal === undefined && accepted !== undefined && (
				<ReviewRequestedNotice
					review={<DetailStackLink entry={reviewLevel(accepted.reviewId)} single />}
				/>
			)}
		</>
	);
}
