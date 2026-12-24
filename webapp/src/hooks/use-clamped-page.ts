import { type QueryKey, type UseQueryResult, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

/**
 * Walks a reader back to the last page of a list when the page they are on no longer exists. A list can shrink while a
 * page number is kept, in the URL or in the component, and only the answer for that page says so.
 *
 * It changes the page number instead of showing another page under it, so an address stays shareable.
 *
 * @returns whether the last answer says that this page does not exist. Show it as loading, because an empty page says
 *     nothing about the list.
 */
export function useClampedPage({
	page,
	query,
	queryKey,
	onPageChange,
}: {
	page: number;
	query: UseQueryResult<{ totalPages: number }, unknown>;
	queryKey: QueryKey;
	onPageChange: (page: number) => void;
}) {
	const client = useQueryClient();
	const totalPages = query.data?.totalPages;
	const isMissing = page > 0 && totalPages !== undefined && page >= totalPages;
	// The list can have grown again, so a page that is being read, or whose read failed, does not move the reader.
	const isGone = isMissing && query.isSuccess && !query.isFetching;

	useEffect(() => {
		if (isGone) {
			// The next visit reads the page again, also while this answer would still be fresh.
			void client.invalidateQueries({ queryKey, exact: true, refetchType: "none" });
			onPageChange(Math.max(0, totalPages - 1));
		}
	}, [client, isGone, onPageChange, queryKey, totalPages]);

	return isMissing;
}
