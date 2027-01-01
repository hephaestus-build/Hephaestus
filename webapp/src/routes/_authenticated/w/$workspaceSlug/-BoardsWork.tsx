import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

import {
	getFigJamInsightsOptions,
	listFigmaFilesInfiniteOptions,
	listFigJamBoardsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodUtcDays } from "@/areas/context/items/activity/activity-period";
import type { WorkSearch } from "@/areas/context/items/activity/activity-search";
import { BoardNumbers } from "@/areas/context/items/figma/BoardNumbers";
import { BoardTable } from "@/areas/context/items/figma/BoardTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { itemLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useNow } from "@/lib/hooks/use-now";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { byProvider } from "@/domain/integrations/registry";
import type { ToolWorkProps } from "./-ToolWork";
import { useWorkConnections } from "./-use-work-connections";

const SIZE = 20;

export default function BoardsWork({ tool, workspaceSlug, search, frame }: ToolWorkProps) {
	const project = search.project?.[0];
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const path = { workspaceSlug };
	const days = periodUtcDays(periodFromSearch(search), today);
	// The read takes no person, so an address that names one must not show the reader's boards as theirs.
	const enabled = search.view === "yours" || search.person === undefined;

	const provider = tool.toUpperCase();
	const Access = byProvider.get(provider)?.memberAccess?.Panel;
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
		...listFigmaFilesInfiniteOptions({ path, query: filter }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const files = useInfiniteQuery({ ...options, enabled: includeFiles, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, files.isError, files.error);
	const filesPaused = usePausedNextPage(options.queryKey, files.fetchStatus);
	const boardsOptions = {
		...listFigJamBoardsInfiniteOptions({ path, query: { ...days, size: SIZE } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const boards = useInfiniteQuery({ ...boardsOptions, enabled: includeBoards });
	useQueryReadRefusal(boardsOptions.queryKey, boards.isError, boards.error);
	const paused = usePausedNextPage(boardsOptions.queryKey, boards.fetchStatus);
	const insights = useQuery({
		...getFigJamInsightsOptions({ path, query: days }),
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
		: undefined;
	// One alert and one Retry for one failure: the list says it, also for the numbers over it.
	const boardFailure =
		boardList?.status === "error" ? combineReadFailures([boards, insights]) : undefined;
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
		insights: includeBoards && !(boardFailure && insights.isError) && (
			<BoardNumbers
				state={panelState(insights, (data) => ({ status: "ready" as const, insights: data }))}
				span={{ from: new Date(days.from), to: new Date(days.to) }}
			/>
		),
		list: (
			<div className="space-y-4">
				{includeFiles &&
					Access &&
					connections?.map((origin) => (
						<Access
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
					state={
						boardFailure ??
						boardList ?? {
							status: "ready",
							boards: [],
							hasMore: false,
							isLoadingMore: false,
							onLoadMore: () => undefined,
						}
					}
					itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				/>
			</div>
		),
	});
}
