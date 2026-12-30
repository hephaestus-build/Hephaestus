import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { ItemLinks } from "@/integrations/define-integration";
import { WorkRow } from "@/integrations/items/WorkRow";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { WorkItemPage } from "./work-reads";

export interface WorkListProps extends Pick<ItemLinks, "itemLink" | "personLink" | "placeLink"> {
	state: PanelState<{ page: WorkItemPage }>;
	hidePlace?: boolean;
	onMore?: (cursor: string) => void;
	loadingMore?: boolean;
}

/** Browse work in a tab or under a person or place. Open a row to read the work in its original tool’s format. */
export function WorkList({ state, onMore, loadingMore = false, ...links }: WorkListProps) {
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
	const { content, total, nextCursor } = state.page;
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
			<ul className="divide-y divide-border" aria-busy={loadingMore}>
				{content.map((item) => (
					<li key={item.id || item.reference.id} className="min-w-0 py-2 first:pt-0">
						<WorkRow item={item} {...links} />
					</li>
				))}
			</ul>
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
