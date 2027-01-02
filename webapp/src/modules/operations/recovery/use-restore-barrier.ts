import { useQuery } from "@tanstack/react-query";
import { adminGetRestoreBarrierOptions } from "@/api/@tanstack/react-query.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The admin notice and Settings observe the same hold, including a release on Settings. */
export function useRestoreBarrier(enabled = true) {
	const barrierOptions = adminGetRestoreBarrierOptions();
	const barrierQuery = useQuery({ ...barrierOptions, enabled });
	useQueryReadRefusal(barrierOptions.queryKey, barrierQuery.isError, barrierQuery.error);
	return { barrierOptions, barrierQuery };
}
