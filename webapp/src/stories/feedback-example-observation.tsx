import type { ResultDetail } from "@/api/types.gen";
import { ReviewResultRow } from "@/areas/reviews/profile/ReviewResultRow";

/** One observation of the example's work, drawn open as the example's routes draw it. */
export function renderExampleObservation(result: ResultDetail) {
	return <ReviewResultRow result={result} defaultOpen />;
}
