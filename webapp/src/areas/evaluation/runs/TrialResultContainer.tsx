import { getPracticeTrialOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { TrialResult } from "./TrialResult";

/** The answer of the practice test that one review ran, for the person who asked for it. */
export function TrialResultContainer({
	workspaceSlug,
	review,
}: {
	workspaceSlug: string;
	review: ReviewDetail;
}) {
	const ended =
		review.origin === "TRIAL" && review.contentState === "SHOWN" && !isActiveReview(review.status);
	const trial = useEvidenceRead({
		...getPracticeTrialOptions({ path: { workspaceSlug, trialId: review.id } }),
		enabled: ended,
	});
	return ended && trial.status === "ready" && trial.data.id === review.id ? (
		<TrialResult practiceName={review.practices[0]?.practiceName} trial={trial.data} />
	) : null;
}
