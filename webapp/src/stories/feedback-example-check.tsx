import type { CheckDetail } from "@/api/types.gen";
import { ReviewCheckRow } from "@/areas/reviews/checks/history/ReviewCheckRow";

/** One check of the example's work, drawn open as the example's routes draw it. */
export function renderExampleCheck(result: CheckDetail) {
	return <ReviewCheckRow check={result} defaultOpen />;
}
