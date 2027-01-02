import { useQuery } from "@tanstack/react-query";

import {
	getMyReviewReadinessOptions,
	getMyReviewReadinessQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { MemberReviewReadiness } from "@/api/types.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const ownReviewReadinessOptions = (workspaceSlug: string) =>
	getMyReviewReadinessOptions({ path: { workspaceSlug } });

/** What starts a review of the reader's work and what prevents it. Absent until the server said it. */
export function useOwnReviewReadiness(workspaceSlug: string): MemberReviewReadiness | undefined {
	const options = ownReviewReadinessOptions(workspaceSlug);
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return read.data;
}

/** This answer in every workspace, for a change that touches them all, such as the reader's AI choice. */
export function ownReviewReadinessQueryScope() {
	const [{ path: _path, ...scope }] = getMyReviewReadinessQueryKey({ path: { workspaceSlug: "" } });
	return [scope];
}
