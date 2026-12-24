import { useInfiniteQuery } from "@tanstack/react-query";

import { listReviewItemsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/components/common/panel-state";
import { ITEM_KIND } from "@/lib/item-kinds";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

const PICKER_PAGE_SIZE = 100;

/** The repositories the workspace monitors, which are the ones it can choose from. */
export type MonitoredRepositoryOptions =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; options: { itemId: string; name: string }[] };

/** Every repository the workspace monitors, read while a picker chooses one of them. */
export function useMonitoredRepositories(
	workspaceSlug: string,
	choosing: boolean,
): MonitoredRepositoryOptions {
	const query = useInfiniteQuery({
		...listReviewItemsInfiniteOptions({
			path: { workspaceSlug },
			query: { itemKind: ITEM_KIND.repository, size: PICKER_PAGE_SIZE },
		}),
		...offsetPageParams,
		enabled: choosing,
	});
	// One repository is chosen from all of them, so the list reads to its end.
	useEveryPage(query);
	if (query.isError) {
		return { status: "error", error: query.error, ...readRetry(query) };
	}
	if (query.isPending || query.hasNextPage) {
		return { status: "loading" };
	}
	// A repository the workspace removed keeps its item, but the workspace no longer monitors it.
	// One with no record behind it has only the kind's word for a label.
	const monitored = new Map(
		loadedPages(query.data)
			.flatMap((page) => page.content)
			.filter((item) => item.removedAt === undefined)
			.map((item) => [item.id, item.provider === undefined ? `Repository ${item.id}` : item.label]),
	);
	return {
		status: "ready",
		options: [...monitored].map(([itemId, name]) => ({ itemId, name })),
	};
}
