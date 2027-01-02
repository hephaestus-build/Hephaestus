import { useQuery } from "@tanstack/react-query";

import { getReviewQuestionsOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewedWork, ReviewQuestions } from "@/api/types.gen";
import { lastReadState, type PanelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface ReviewQuestionsRequest {
	workspaceSlug: string;
	work: ReviewedWork;
	/** Only the work in this repository, channel or other place. */
	parentItemId?: number;
	/** How many days back the answers go. The status of a question always reads the last 90 days. */
	days: number;
}

/** The questions that reviews answered in this time, and what Learning knows about them. */
export function useReviewQuestions({
	workspaceSlug,
	...query
}: ReviewQuestionsRequest): PanelState<{ reviewed: ReviewQuestions }> {
	const options = getReviewQuestionsOptions({ path: { workspaceSlug }, query });
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return lastReadState(read, (reviewed) => ({ status: "ready" as const, reviewed }));
}
