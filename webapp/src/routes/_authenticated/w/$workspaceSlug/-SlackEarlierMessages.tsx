import { useInfiniteQuery } from "@tanstack/react-query";
import type { ReactNode } from "react";

import { listSlackThreadMessagesInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { EarlierMessages, type EarlierMessagesProps } from "@/integrations/items/EarlierMessages";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

function SlackEarlierMessages({ workspaceSlug, itemId, cursor, children }: EarlierMessagesProps) {
	const options = {
		...listSlackThreadMessagesInfiniteOptions({
			path: { workspaceSlug, itemId },
			query: { cursor },
		}),
		initialPageParam: cursor,
		getNextPageParam: nextCursorOf,
	};
	// Nothing reads until the reader, or a link to an old message, asks for the first page.
	const pages = useInfiniteQuery({ ...options, enabled: false, retry: false, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, pages.isError, pages.error);
	const newestFirst = (pages.data?.pages ?? []).flatMap(({ content }) => content);
	return children({
		replies: newestFirst.reverse(),
		hasMore: pages.data === undefined || pages.hasNextPage,
		isLoadingMore: pages.isFetching,
		loadMoreError: pages.isError ? pages.error : undefined,
		onLoadMore: () => {
			void pages.fetchNextPage({ cancelRefetch: false });
		},
	});
}

export function SlackEarlierMessagesProvider({ children }: { children: ReactNode }) {
	return <EarlierMessages value={SlackEarlierMessages}>{children}</EarlierMessages>;
}
