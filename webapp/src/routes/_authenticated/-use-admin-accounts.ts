import { useInfiniteQuery } from "@tanstack/react-query";
import { useEffect, useEffectEvent } from "react";
import { adminListUsersInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { AccountSearch } from "@/areas/accounts/admin/users/account-search";
import { useSearchState } from "@/lib/search-params";
import { useAuth } from "@/runtime/auth/AuthContext";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useAdminAccounts(search: AccountSearch) {
	const setSearch = useSearchState();
	const { getUserId } = useAuth();
	const userId = getUserId();
	const listOptions = adminListUsersInfiniteOptions({ query: { size: 25 } });
	const query = useInfiniteQuery({ ...listOptions, ...offsetPageParams });
	useQueryReadRefusal(listOptions.queryKey, query.isError, query.error);
	const paused = usePausedNextPage(listOptions.queryKey, query.fetchStatus);
	const state = pagedListState(
		query,
		(account) => String(account.id ?? account.primaryEmail),
		paused,
	);
	// Filtering runs locally. Read through the last page, but wait for an explicit retry after a failure.
	const searching = Boolean(search.q?.trim()) || search.group !== undefined;
	const searchContinues =
		searching &&
		state.status === "ready" &&
		state.hasMore &&
		!state.isLoadingMore &&
		state.isRefreshing !== true &&
		state.loadMoreError === undefined &&
		state.refreshFailure === undefined;
	const continueSearch = useEffectEvent(() => {
		if (state.status === "ready") {
			state.onLoadMore();
		}
	});
	useEffect(() => {
		if (searchContinues) {
			continueSearch();
		}
	}, [searchContinues]);

	const onSearchChange = (next: AccountSearch) => {
		void setSearch((previous) => ({ ...previous, q: next.q, group: next.group }), {
			replace: true,
		});
	};
	return {
		queryKey: listOptions.queryKey,
		accounts: {
			state,
			search,
			onSearchChange,
			currentUserId: userId == null ? undefined : Number(userId),
		},
	};
}
