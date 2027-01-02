import { useInfiniteQuery } from "@tanstack/react-query";
import { adminGetRestoreBarrierInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The admin notice and Settings observe the same hold, including a release on Settings. */
export function useRestoreBarrier(enabled = true) {
	const barrierOptions = adminGetRestoreBarrierInfiniteOptions({ query: { size: 50 } });
	const barrierQuery = useInfiniteQuery({
		...barrierOptions,
		enabled,
		initialPageParam: { query: { cursor: undefined } },
		getNextPageParam: ({ sends }) => nextCursorOf(sends),
	});
	useQueryReadRefusal(barrierOptions.queryKey, barrierQuery.isError, barrierQuery.error);
	return { barrierOptions, barrierQuery };
}
