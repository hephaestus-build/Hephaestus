import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

import {
	getFigJamInsightsOptions,
	listFigmaFilesOptions,
	listFigJamBoardsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodUtcDays } from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { BoardNumbers } from "@/areas/work/figma/BoardNumbers";
import { BoardTable } from "@/areas/work/figma/BoardTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { useNow } from "@/hooks/use-now";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { FigmaAccess } from "./-FigmaAccess";
import type { ToolWorkProps } from "./-ToolWork";
import { useWorkConnections } from "./-use-work-connections";

const SIZE = 20;

export default function BoardsWork({ workspaceSlug, search, frame }: ToolWorkProps) {
	const project = search.project?.[0];
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const path = { workspaceSlug };
	const days = periodUtcDays(periodFromSearch(search), today);
	// The read takes no person, so an address that names one must not show the reader's boards as theirs.
	const enabled = search.view === "yours" || search.person === undefined;

	const connections = useWorkConnections(workspaceSlug)?.filter(
		(origin) => origin.provider === "FIGMA" && /^[1-9]\d*$/u.test(origin.sourceKey),
	);
	const [name, setName] = useState("");
	const [offset, setOffset] = useState(0);
	const filter = { name: project === undefined ? name : `folder:${project}`, offset };
	const includeFiles =
		enabled && (!search.type || search.type.length === 0 || search.type.includes("figma.file"));
	const includeBoards =
		enabled &&
		(!includeFiles || !filter.name) &&
		(!search.type || search.type.length === 0 || search.type.includes("figma.board"));
	const options = listFigmaFilesOptions({ path, query: filter });
	const files = useQuery({ ...options, enabled: includeFiles, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, files.isError, files.error);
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
					setOffset(0);
					if (id !== project) {
						setSearch({ project: id === undefined ? undefined : [id] });
					}
				}}
			>
				<Input
					key={filter.name}
					name="design"
					aria-label="File name or project ID"
					placeholder="File name or project ID"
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
							setOffset(0);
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
		insights: includeBoards && (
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
							? panelState(files, ({ files: items, incomplete, nextOffset }) => ({
									status: "ready" as const,
									items,
									incomplete: incomplete === true,
									previous:
										filter.offset > 0 ? () => setOffset(Math.max(0, offset - SIZE)) : undefined,
									next: nextOffset === undefined ? undefined : () => setOffset(nextOffset),
								}))
							: undefined
					}
					state={
						includeBoards
							? infiniteListState(
									boards,
									(pages) => ({
										boards: pages.flatMap(({ content }) => content),
										total: insights.data?.boards,
									}),
									paused,
								)
							: {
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
