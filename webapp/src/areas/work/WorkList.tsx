import { isSameDay, isSameYear } from "date-fns";
import type { ReactElement, ReactNode } from "react";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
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
import { useIsMobile } from "@/hooks/use-mobile";
import { useNow } from "@/hooks/use-now";
import type { ItemLinks } from "@/integrations/define-integration";
import { ItemScope } from "@/integrations/items/ItemReference";
import { workColumns, WorkCell } from "@/integrations/items/WorkCell";
import { WorkRow } from "@/integrations/items/WorkRow";
import { workType } from "@/integrations/registry";
import { formatTime, formatShortDay, formatDateTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { firstNonBlank } from "@/lib/text";
import type { WorkItem, WorkCount, WorkItemPage } from "./work-reads";

export interface WorkListProps extends Pick<ItemLinks, "personLink" | "placeLink"> {
	itemLink?: (id: string, loadedIds: readonly string[]) => ReactElement;
	state: PanelState<{ page: WorkItemPage; total?: WorkCount }>;
	hidePlace?: boolean;
	typeFilter?: { tool: string; kind: string };
	section?: { showAllLink: ReactElement; limit?: number; waiting?: ReactNode };
	onMore?: (cursor: string) => void;
	loadingMore?: boolean;
}

function reasonFor(item: WorkItem) {
	const reason = firstNonBlank(item.reason);
	return reason === item.reference.state?.name ? undefined : reason;
}

function rowKey(item: WorkItem) {
	return JSON.stringify([item.reference.origin.sourceKey, item.kind, item.id || item.reference.id]);
}

function changeLabel(at: Date, now: number) {
	if (isSameDay(at, now)) {
		return formatTime(at);
	}
	return isSameYear(at, now) ? formatShortDay(at) : `${formatShortDay(at)} ${at.getFullYear()}`;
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
	...links
}: Omit<WorkListProps, "section">) {
	const mobile = useIsMobile();
	const now = useNow();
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
	const link = itemLink ? (id: string) => itemLink(id, loadedIds) : undefined;
	const columns = typeFilter && !mobile ? workColumns(typeFilter.tool, typeFilter.kind) : undefined;
	const more = nextCursor !== undefined && onMore !== undefined;
	if (content.length === 0 && !more) {
		return <EmptyState variant="plain" title="No work in this period" />;
	}
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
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
									<TableHead key={column.key} scope="col" numeric={column.key === "comments"}>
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
											numeric={column.key === "comments"}
											className={index === 0 ? "w-full min-w-56 whitespace-normal" : undefined}
										>
											<WorkCell column={column} item={item} itemLink={link} {...links} />
											{column.key === "title" && reasonFor(item) !== undefined && (
												<p className="text-xs wrap-anywhere text-muted-foreground">
													{reasonFor(item)}
												</p>
											)}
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
								<WorkRow item={item} itemLink={link} hideTime aside={reasonFor(item)} {...links} />
								{item.lastEventAt && (
									<time
										className="pe-2 pt-3 text-end text-xs whitespace-nowrap text-muted-foreground tabular-nums"
										dateTime={item.lastEventAt.toISOString()}
										title={formatDateTime(item.lastEventAt)}
									>
										<span className="sr-only">Last change </span>
										{changeLabel(item.lastEventAt, now)}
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
