import { useInfiniteQuery } from "@tanstack/react-query";

import { listChecksOfQuestionInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewedWork } from "@/api/types.gen";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { QuestionAnswersState } from "./QuestionAnswers";

const SIZE = 20;

export interface QuestionAnswersRequest {
	workspaceSlug: string;
	questionId: number;
	work: ReviewedWork;
	/** Only the work in this repository, channel or other place. */
	parentItemId?: number;
	/** How many days back the answers go. */
	days: number;
}

/** The answers to one question over several pieces of work, the newest first. */
export function useQuestionAnswers({
	workspaceSlug,
	questionId,
	...filters
}: QuestionAnswersRequest): QuestionAnswersState {
	const path = { workspaceSlug, questionId };
	const options = {
		...listChecksOfQuestionInfiniteOptions({ path, query: { ...filters, size: SIZE } }),
		initialPageParam: { path, query: { ...filters, cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const read = useInfiniteQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return infiniteListState(
		read,
		(pages) => ({ rows: pages.flatMap(({ content }) => content) }),
		usePausedNextPage(options.queryKey, read.fetchStatus),
	);
}
