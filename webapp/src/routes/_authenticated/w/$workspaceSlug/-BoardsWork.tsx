import { useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getFigJamInsightsOptions,
	listFigJamBoardsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodUtcDays } from "@/areas/work/activity/activity-period";
import { BoardNumbers } from "@/areas/work/figma/BoardNumbers";
import { BoardTable } from "@/areas/work/figma/BoardTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { useNow } from "@/hooks/use-now";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { panelState } from "@/lib/panel-state";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ToolWorkProps } from "./-ToolWork";

const SIZE = 20;

/**
 * The FigJam boards under Work: their numbers and their list. Both views show the reader's own
 * boards, because nobody can open the board that another person submitted.
 */
export default function BoardsWork({ workspaceSlug, search, frame }: ToolWorkProps) {
	const today = new Date(useNow());
	const path = { workspaceSlug };
	const days = periodUtcDays(periodFromSearch(search), today);
	// The read takes no person, so an address that names one must not show the reader's boards as theirs.
	const enabled = search.view === "yours" || search.person === undefined;

	const boardsOptions = {
		...listFigJamBoardsInfiniteOptions({ path, query: { ...days, size: SIZE } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const boards = useInfiniteQuery({ ...boardsOptions, enabled });
	useQueryReadRefusal(boardsOptions.queryKey, boards.isError, boards.error);
	const paused = usePausedNextPage(boardsOptions.queryKey, boards.fetchStatus);
	const insights = useQuery({ ...getFigJamInsightsOptions({ path, query: days }), enabled });

	if (!enabled) {
		return frame({
			list: (
				<EmptyState
					variant="plain"
					title="Boards are private"
					description="Only the person who submitted a board can see it. Clear the person to see your own boards."
				/>
			),
		});
	}
	return frame({
		insights: (
			<BoardNumbers
				state={panelState(insights, (data) => ({ status: "ready" as const, insights: data }))}
				span={{ from: new Date(days.from), to: new Date(days.to) }}
			/>
		),
		list: (
			<BoardTable
				state={infiniteListState(
					boards,
					(pages) => ({
						boards: pages.flatMap(({ content }) => content),
						total: insights.data?.boards,
					}),
					paused,
				)}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			/>
		),
	});
}
