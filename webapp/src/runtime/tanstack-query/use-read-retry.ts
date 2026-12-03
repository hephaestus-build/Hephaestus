import type { UseQueryResult } from "@tanstack/react-query";
import { useState } from "react";

import type { LoadState } from "@/components/common/panel-state";

type ReadQuery = Pick<
	UseQueryResult<unknown, unknown>,
	"error" | "isError" | "isLoadingError" | "isPending" | "refetch"
>;

/**
 * The error branch of a read, kept through its own Retry. With an empty cache, TanStack Query clears
 * the error and reports pending while it fetches again, so a route that renders its skeleton then
 * takes away the focused Retry button. This keeps the error branch, with the last reason and a pending
 * Retry, until that fetch settles. `subject` names what the read is about, such as the workspace, so
 * a retry for one workspace does not hold the error branch for the next.
 */
export function useReadRetry(
	query: ReadQuery,
	subject?: string,
): Extract<LoadState, { status: "error" }> | undefined {
	const [retry, setRetry] = useState<{ subject: string | undefined; error: unknown }>();
	const activeRetry = retry?.subject === subject ? retry : undefined;

	if (!query.isError && !(query.isPending && activeRetry !== undefined)) {
		return undefined;
	}

	return {
		status: "error",
		error: query.isError ? query.error : activeRetry?.error,
		pending: activeRetry !== undefined,
		onRetry: () => {
			if (activeRetry !== undefined) {
				return;
			}
			if (!query.isLoadingError) {
				void query.refetch();
				return;
			}

			// TanStack Query clears the first error while it fetches with an empty cache.
			const attempt = { subject, error: query.error };
			setRetry(attempt);
			void query.refetch().finally(() => {
				setRetry((current) => (current === attempt ? undefined : current));
			});
		},
	};
}
