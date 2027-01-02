import { useInfiniteQuery } from "@tanstack/react-query";

import { listOpenFindingsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewedWork } from "@/api/types.gen";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { OpenFindingsState } from "./OpenFindings";

const SIZE = 20;

export interface OpenFindingsRequest {
	workspaceSlug: string;
	/** The learning entry that the Findings name or count for. Null for those that name none. Absent for all. */
	entry?: string | null;
	work: ReviewedWork;
	/** Only the work in this repository, channel or other place. */
	parentItemId?: number;
	/** How many days back the Findings go. */
	days: number;
}

/** The Findings that still count, the newest first. */
export function useOpenFindings({
	workspaceSlug,
	entry,
	...filters
}: OpenFindingsRequest): OpenFindingsState {
	const path = { workspaceSlug };
	const query = { ...filters, entry: entry ?? undefined, size: SIZE };
	const options = {
		...listOpenFindingsInfiniteOptions({ path, query }),
		initialPageParam: { path, query: { ...query, cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const read = useInfiniteQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return infiniteListState(
		read,
		(pages) => {
			const findings = pages.flatMap(({ content }) => content);
			// The server has no filter for a Finding without an entry.
			return {
				rows: entry === null ? findings.filter(({ entries }) => entries.length === 0) : findings,
			};
		},
		usePausedNextPage(options.queryKey, read.fetchStatus),
	);
}
