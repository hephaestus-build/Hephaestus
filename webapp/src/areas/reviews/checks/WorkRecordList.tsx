import type { ComponentProps, ReactNode } from "react";

import type { ItemRef } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemScope } from "@/domain/items/ItemReference";
import { refText } from "@/domain/items/ladder";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

const FIRST_ROWS = 5;

/** An admin who is no member reads a review inside administration. */
export type ReviewLinkView = ComponentProps<typeof ReviewLink>["view"];

export type WorkRecordListState<Row> = PanelState<{ rows: readonly Row[] } & MorePages>;

interface WorkRecord {
	id: string;
	work: ItemRef;
}

export interface WorkRecordListProps<Row extends WorkRecord> {
	/** The accessible name of the list. */
	label: string;
	/** What the rows are, as in "We could not load the answers". */
	items: string;
	empty: { title: string; description: string };
	state: WorkRecordListState<Row>;
	renderRow: (row: Row) => ReactNode;
}

/** What reviews recorded about several pieces of work, the newest first. Each row names its work. */
export function WorkRecordList<Row extends WorkRecord>({
	label,
	items,
	empty,
	state,
	renderRow,
}: WorkRecordListProps<Row>) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label={`Loading ${items}…`}>
				<Placeholders rows={FIRST_ROWS} />
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title={`We could not load the ${items}`}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { rows, refreshFailure, hasMore, isLoadingMore } = state;
	const none = rows.length === 0;
	return (
		<div className="flex min-w-0 flex-col gap-4">
			{refreshFailure && (
				<QueryErrorAlert
					error={refreshFailure.error}
					title={`We could not refresh the ${items}`}
					pending={refreshFailure.pending}
					onRetry={refreshFailure.onRetry}
				/>
			)}
			{none && !hasMore && <EmptyState {...empty} />}
			{!none && (
				<ItemScope items={rows.map(({ work }) => work.reference)}>
					<ul aria-label={label} className="divide-y text-sm">
						{rows.map((row) => (
							<li key={row.id} className="flex min-w-0 flex-col gap-2 py-3 first:pt-0 last:pb-0">
								{renderRow(row)}
							</li>
						))}
					</ul>
				</ItemScope>
			)}
			{isLoadingMore && <Placeholders rows={LOADING_MORE_ROWS} />}
			{/* A page without a row can have a next one, so the first rows come without a press. */}
			<LoadMore {...state} items={`earlier ${items}`} loadOnPress={!none} />
		</div>
	);
}

/** The time that orders the rows, in its own words, and the way to the review. */
export function RecordedInReview({
	workspaceSlug,
	reviewId,
	work,
	timeLabel,
	at,
	view,
}: {
	workspaceSlug: string;
	reviewId: string;
	work: ItemRef;
	/** What the time is the time of, such as "Recorded". */
	timeLabel: string;
	at: Date;
	view?: ReviewLinkView;
}) {
	return (
		<p className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
			<span>
				{timeLabel} <ReviewDayTime at={at} />
			</span>
			<InlineLink render={<ReviewLink {...{ workspaceSlug, reviewId, view }} />}>
				Open review<span className="sr-only"> of {refText(work.reference, "short")}</span>
			</InlineLink>
		</p>
	);
}

function Placeholders({ rows }: { rows: number }) {
	return (
		<div aria-hidden className="flex flex-col gap-3">
			{Array.from({ length: rows }, (_, index) => (
				<Skeleton key={index} className="h-20 w-full" />
			))}
		</div>
	);
}
