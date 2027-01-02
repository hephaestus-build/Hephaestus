import type { ReactElement, ReactNode } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHeader,
	TableHead,
	TableRow,
	TableBody,
	TableCell,
} from "@/components/ui/table";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";
import { workType } from "@/domain/integrations/registry";
import { ItemScope } from "@/domain/items/ItemReference";
import { useIsMobile } from "@/lib/hooks/use-mobile";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { andList } from "@/lib/text";
import { workColumns, WorkCell } from "@/modules/context/queries/work/WorkCell";
import { WorkRow } from "@/modules/context/queries/work/WorkRow";
import { NoWork, StillImporting } from "./NoWork";
import type { WorkItem, WorkCount, WorkItemPage } from "./work-reads";

export interface WorkListProps extends Pick<ItemLinks, "personLink"> {
	itemLink?: (id: string, type: string | undefined, loadedIds: readonly string[]) => ReactElement;
	state: PanelState<{ page: WorkItemPage; total?: WorkCount }>;
	hidePlace?: boolean;
	/** The list is not in the order of time: a row has only the time that its tool gives it. */
	hideTime?: boolean;
	/** The list has the work as it is now, not the work of a period. */
	current?: boolean;
	/** The names of the tools of the list whose first import still runs. The list says so, also when it is empty. */
	importing?: readonly string[];
	typeFilter?: { tool: string; kind: string };
	section?: { showAllLink: ReactElement; limit?: number; waiting?: ReactNode };
	onMore?: (cursor: string) => void;
	loadingMore?: boolean;
}

function rowKey(item: WorkItem) {
	return JSON.stringify([item.reference.origin.sourceKey, item.kind, item.id || item.reference.id]);
}

/** Read one type of work with its native columns. A person’s panel uses compact rows for related work. */
export function WorkList({ section, ...props }: WorkListProps) {
	if (!section) {
		return <ListRows {...props} />;
	}
	const { typeFilter, state } = props;
	const label = typeFilter ? workType(typeFilter.tool, typeFilter.kind)?.label : undefined;
	const title = label ?? "Work";
	return (
		<Section
			title={title}
			actions={
				<InlineLink render={section.showAllLink}>
					Show all<span className="sr-only"> {title.toLowerCase()}</span>
				</InlineLink>
			}
		>
			{section.waiting}
			<ListRows
				{...props}
				onMore={undefined}
				loadingMore={false}
				state={
					state.status === "ready"
						? { ...state, page: { content: state.page.content.slice(0, section.limit ?? 8) } }
						: state
				}
			/>
		</Section>
	);
}

function ListRows({
	state,
	typeFilter,
	onMore,
	loadingMore = false,
	itemLink,
	hideTime = false,
	current = false,
	importing,
	...links
}: Omit<WorkListProps, "section">) {
	const mobile = useIsMobile();
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading work…">
				<div className="space-y-2">
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load work" {...state} />;
	}
	const {
		page: { content, nextCursor },
		total,
	} = state;
	const loadedIds = content.map((item) => item.id).filter(Boolean);
	const link = itemLink ? (id: string, type?: string) => itemLink(id, type, loadedIds) : undefined;
	const columns = typeFilter && !mobile ? workColumns(typeFilter.tool, typeFilter.kind) : undefined;
	const more = nextCursor !== undefined && onMore !== undefined;
	if (content.length === 0 && !more) {
		return (
			<NoWork title={current ? "No work here" : "No work in this period"} importing={importing} />
		);
	}
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
			<StillImporting importing={importing} />
			{total && (
				<p role="status" className="text-sm text-muted-foreground">
					{formatNumber(total.count)} {total.count === 1 ? "result" : "results"}
				</p>
			)}
			<ItemScope items={content.map((item) => item.reference)}>
				{columns && columns.length > 0 ? (
					<Table aria-label="Work" aria-busy={loadingMore}>
						<TableHeader>
							<TableRow variant="static">
								{columns.map((column) => (
									<TableHead key={column.key} scope="col">
										{column.label}
									</TableHead>
								))}
							</TableRow>
						</TableHeader>
						<TableBody>
							{content.map((item) => (
								<TableRow key={rowKey(item)}>
									{columns.map((column, index) => (
										<TableCell
											key={column.key}
											className={index === 0 ? "w-full min-w-56 whitespace-normal" : undefined}
										>
											<WorkCell column={column} item={item} itemLink={link} {...links} />
										</TableCell>
									))}
								</TableRow>
							))}
						</TableBody>
					</Table>
				) : (
					<ul
						className="grid grid-cols-[minmax(0,1fr)_auto] divide-y divide-border"
						aria-busy={loadingMore}
					>
						{content.map((item) => (
							<li
								key={rowKey(item)}
								className="col-span-full grid grid-cols-subgrid items-start gap-x-2"
							>
								<WorkRow
									item={item}
									itemLink={link}
									reason={item.reason}
									aside={
										item.requestedTeams &&
										item.requestedTeams.length > 0 &&
										`Requested from ${andList.format(item.requestedTeams)}`
									}
									{...links}
								/>
								{!hideTime && item.lastEventAt && (
									<time
										className="pe-2 pt-3 text-end text-xs whitespace-nowrap text-muted-foreground"
										dateTime={item.lastEventAt.toISOString()}
									>
										<span className="sr-only">Last change </span>
										<RelativeTime value={item.lastEventAt} />
									</time>
								)}
							</li>
						))}
					</ul>
				)}
			</ItemScope>
			{loadingMore && <Skeleton className="h-14 w-full" />}
			{onMore && (
				<LoadMore
					items="more work"
					loadOnPress
					hasMore={more}
					isLoadingMore={loadingMore}
					onLoadMore={() => {
						if (nextCursor !== undefined) {
							onMore(nextCursor);
						}
					}}
				/>
			)}
		</div>
	);
}
