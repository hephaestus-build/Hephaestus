import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { lazy, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
	filePages,
	boardPages,
	boardInsights,
} from "@/modules/context/integrations/figma/work/figma-work-cache";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { itemLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useNow } from "@/lib/hooks/use-now";
import { panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { BoardNumbers } from "@/modules/context/integrations/figma/work/BoardNumbers";
import { BoardTable } from "@/modules/context/integrations/figma/work/BoardTable";
import {
	periodFromSearch,
	periodUtcDays,
} from "@/modules/context/queries/activity/activity-period";
import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";
import { listWithNumbers } from "@/modules/context/queries/work/list-failure";
import type { ToolWorkProps } from "@/modules/context/queries/work/tool-work";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useWorkConnections } from "./-use-work-connections";

const FigmaAccess = lazy(async () => {
	const access = await import("@/app/work/FigmaAccessContainer");
	return { default: access.FigmaAccessContainer };
});

const SIZE = 20;

/** The filters leave boards out, so the page does not read them. */
const NO_BOARDS = {
	status: "ready" as const,
	boards: [],
	total: undefined,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: () => undefined,
};

export default function BoardsWork({ tool, workspaceSlug, search, frame }: ToolWorkProps) {
	const project = search.project?.[0];
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const path = { workspaceSlug };
	const days = periodUtcDays(periodFromSearch(search), today);
	// The read takes no person, so an address that names one must not show the reader's boards as theirs.
	const enabled = search.view === "yours" || search.person === undefined;

	const provider = tool.toUpperCase();
	const connections = useWorkConnections(workspaceSlug)?.filter(
		(origin) => origin.provider === provider && /^[1-9]\d*$/u.test(origin.sourceKey),
	);
	const [name, setName] = useState("");

	const filter = { name: project === undefined ? name : `folder:${project}`, size: SIZE };
	const includeFiles =
		enabled && (!search.type || search.type.length === 0 || search.type.includes("figma.file"));
	const includeBoards =
		enabled &&
		(!includeFiles || !filter.name) &&
		(!search.type || search.type.length === 0 || search.type.includes("figma.board"));
	const options = {
		...filePages(workspaceSlug, filter),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const files = useInfiniteQuery({ ...options, enabled: includeFiles, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, files.isError, files.error);
	const filesPaused = usePausedNextPage(options.queryKey, files.fetchStatus);
	const boardsOptions = {
		...boardPages(workspaceSlug, { ...days, size: SIZE }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const boards = useInfiniteQuery({ ...boardsOptions, enabled: includeBoards });
	useQueryReadRefusal(boardsOptions.queryKey, boards.isError, boards.error);
	const paused = usePausedNextPage(boardsOptions.queryKey, boards.fetchStatus);
	const insights = useQuery({
		...boardInsights(workspaceSlug, days),
		enabled: includeBoards,
	});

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
	const boardList = includeBoards
		? infiniteListState(
				boards,
				(pages) => ({
					boards: pages.flatMap(({ content }) => content),
					total: insights.data?.boards,
				}),
				paused,
			)
		: NO_BOARDS;
	const { list, showNumbers } = listWithNumbers(boardList, boards, [insights]);
	return frame({
		filters: includeFiles && (
			<form
				className="flex items-center gap-2"
				onSubmit={(event) => {
					event.preventDefault();
					const value = new FormData(event.currentTarget).get("design");
					if (typeof value !== "string") {
						return;
					}
					const typed = value.trim();
					const id = /^\d{1,30}$/u.test(typed) ? typed : undefined;
					setName(id === undefined ? typed : "");

					if (id !== project) {
						setSearch({ project: id === undefined ? undefined : [id] });
					}
				}}
			>
				<Input
					key={filter.name}
					name="design"
					aria-label="File name or folder ID"
					placeholder="File name or folder ID"
					maxLength={1024}
					defaultValue={project ?? filter.name}
				/>
				<Button size="sm" type="submit" variant="outline">
					Find
				</Button>
				{filter.name && (
					<Button
						size="sm"
						type="button"
						variant="ghost"
						onClick={() => {
							setName("");

							if (project !== undefined) {
								setSearch({ project: undefined });
							}
						}}
					>
						Clear
					</Button>
				)}
			</form>
		),
		insights: includeBoards && showNumbers && (
			<BoardNumbers
				state={panelState(insights, (data) => ({ status: "ready" as const, insights: data }))}
				span={{ from: new Date(days.from), to: new Date(days.to) }}
			/>
		),
		list: (
			<div className="space-y-4">
				{includeFiles &&
					connections?.map((origin) => (
						<FigmaAccess
							key={origin.sourceKey}
							workspaceSlug={workspaceSlug}
							connectionId={Number(origin.sourceKey)}
							onChange={async () => files.refetch()}
						/>
					))}
				<BoardTable
					files={
						includeFiles
							? infiniteListState(
									files,
									(pages) => ({ items: pages.flatMap((page) => page.content) }),
									filesPaused,
								)
							: undefined
					}
					state={list}
					itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				/>
			</div>
		),
	});
}
