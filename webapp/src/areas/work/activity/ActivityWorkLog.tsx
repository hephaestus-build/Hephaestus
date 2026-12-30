import { isSameDay, startOfDay, subDays } from "date-fns";
import { type ReactNode, useId } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { isVisibleReference } from "@/lib/item-reference";

import type { ActivityWork, UserInfo, WorkItem } from "@/api/types.gen";
import { SectionLabel } from "@/components/patterns/page/SectionLabel";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { ItemReference, RefGroup, ItemScope } from "@/integrations/items/ItemReference";
import { formatTime, formatWeekdayDay } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { ActionChips } from "./ActionChip";
import { useActivityGrammar } from "./activity-grammar";
import { goneWork } from "./activity-kind-defs";
import { ActivityEmpty } from "./ActivityEmpty";
import type { CopyWorkActionProps } from "./CopyWorkAction";

/** The work facts a timeline renders; public reads need no account or review metadata. */
export type ActivityWorkLogItem = Pick<ActivityWork, "id" | "actions" | "lastOccurredAt"> & {
	work?: Pick<WorkItem, "reference" | "author">;
	people?: UserInfo[];
};

/**
 * A work log once its first page is in: the work loaded so far, the paging, whether it is the
 * previous range's standing in while the range just chosen loads. A supplied `copy` offers the whole
 * range as text; without it, the region offers no copy action.
 */
export type ActivityWorkLogState = PanelState<
	{
		items: ActivityWorkLogItem[];
		stale: boolean;
		copy?: CopyWorkActionProps;
		/** A sync is running, so an empty list may not stay empty. */
		syncing?: boolean;
	} & MorePages
>;

/**
 * Whose work the log lists: one person's, whose rows name the author only when it is someone else,
 * or several people's, whose rows show who received credit.
 */
export type WorkLogSubject = { people: "one"; userId?: number } | { people: "several" };

export interface ActivityWorkLogProps {
	state: ActivityWorkLogState;
	subject: WorkLogSubject;
}

const SKELETON_ROWS = 4;

/**
 * What happened, one row per pull request or issue rather than per event — forty comments on one
 * pull request are one row with "40" — newest first and grouped by the local day of the latest
 * event. Each row leads with the work and opens it on the provider.
 */
export function ActivityWorkLog({ state, subject }: ActivityWorkLogProps) {
	const nowMs = useNow();
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load activity"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading activity…">
				<div className="space-y-2">
					<Skeleton className="h-4 w-24" />
					<WorkLogRowsSkeleton rows={SKELETON_ROWS} />
				</div>
			</LoadingRegion>
		);
	}
	// The work already read stays, but a reader must know it may be out of date.
	const refreshAlert =
		state.refreshFailure === undefined ? undefined : (
			<QueryErrorAlert
				error={state.refreshFailure.error}
				title="We could not refresh activity"
				pending={state.refreshFailure.pending}
				onRetry={state.refreshFailure.onRetry}
			/>
		);
	if (state.items.length === 0) {
		return (
			<div className="space-y-6">
				{refreshAlert}
				<ActivityEmpty syncing={state.syncing} />
			</div>
		);
	}
	const today = new Date(nowMs);
	return (
		<div
			aria-busy={state.stale || state.isLoadingMore || undefined}
			className="space-y-6"
			data-stale={state.stale}
		>
			{refreshAlert}
			<ItemScope items={workLogReferences(state.items)}>
				{groupByDay(state.items).map(({ day, items }) => (
					<DayGroup key={day.getTime()} label={dayLabel(day, today)}>
						{items.map((item) => (
							<WorkLogRow
								key={item.id}
								item={item}
								subject={subject}
								when={
									<time dateTime={item.lastOccurredAt.toISOString()}>
										{formatTime(item.lastOccurredAt)}
									</time>
								}
							/>
						))}
					</DayGroup>
				))}
			</ItemScope>
			{/* An earlier page starts at an earlier day, so its placeholder is a day of rows. */}
			{state.isLoadingMore && <DayGroupSkeleton rows={LOADING_MORE_ROWS} />}
			<LoadMore
				hasMore={state.hasMore}
				isLoadingMore={state.isLoadingMore}
				isRefreshing={state.isRefreshing}
				loadMoreError={state.loadMoreError}
				onLoadMore={state.onLoadMore}
				items="earlier activity"
			/>
		</div>
	);
}

/** A day's label over its rows, in the shape of the log's own, while an earlier page loads. */
function DayGroupSkeleton({ rows }: { rows: number }) {
	return (
		<div aria-hidden data-loading-row className="flex flex-col gap-2">
			<Skeleton className="h-4 w-24" />
			<WorkLogRowsSkeleton rows={rows} />
		</div>
	);
}

/** Rows in the shape of the log's own, while they load. */
export function WorkLogRowsSkeleton({ rows }: { rows: number }) {
	return (
		<ItemGroup render={<ul />} variant="outline" aria-hidden>
			{Array.from({ length: rows }, (_, index) => (
				<Item render={<li />} key={index} variant="row" size="sm" className="items-start">
					<Skeleton className="size-4 rounded-full" />
					<div className="flex-1 space-y-2">
						<Skeleton className="h-4 w-2/3" />
						<Skeleton className="h-3 w-1/4" />
					</div>
					<Skeleton className="h-4 w-20" />
				</Item>
			))}
		</ItemGroup>
	);
}

/** One day's rows, named by the day as a list label rather than a heading, whatever level holds it. */
function DayGroup({ label, children }: { label: string; children: ReactNode }) {
	const labelId = useId();
	return (
		<div className="flex flex-col gap-2">
			<SectionLabel id={labelId}>{label}</SectionLabel>
			<ItemGroup variant="outline" render={<ol />} aria-labelledby={labelId}>
				{children}
			</ItemGroup>
		</div>
	);
}

export function workLogReferences(items: readonly ActivityWorkLogItem[]) {
	return items.flatMap(({ work }) =>
		work
			? [
					work.reference,
					...(isVisibleReference(work.reference) && work.author ? [work.author.reference] : []),
				]
			: [],
	);
}

/** One pull request or issue: its link and place, what happened on it, whose work that was, and when. */
export function WorkLogRow({
	item,
	subject,
	when,
}: {
	item: ActivityWorkLogItem;
	subject: WorkLogSubject;
	when: ReactNode;
}) {
	const { work } = item;
	const provider = isVisibleReference(work?.reference) ? work.reference.origin.provider : undefined;
	const grammar = useActivityGrammar(provider);
	const author =
		isVisibleReference(work?.reference) &&
		work.author &&
		(subject.people === "several" || work.author.id !== subject.userId)
			? work.author
			: undefined;
	return (
		<Item data-agent-hidden render={<li />} variant="row" size="sm" className="items-start">
			<ItemContent className="min-w-0 basis-56 gap-1">
				<ItemTitle className="w-full min-w-0 font-medium">
					{work ? (
						<ItemReference to={work.reference} level="rich" />
					) : (
						<span className="text-muted-foreground">
							{goneWork(
								item.actions.map((action) => action.kind),
								grammar.adapter?.change,
							)}
						</span>
					)}
				</ItemTitle>
				{author && (
					<ItemDescription className="text-xs">
						by <ItemReference to={author.reference} level="named" />
					</ItemDescription>
				)}
			</ItemContent>
			<ItemActions className="flex-wrap gap-x-4 gap-y-2">
				<ActionChips actions={item.actions} display="work" provider={provider} />
				{subject.people === "several" && item.people !== undefined && item.people.length > 0 && (
					<RefGroup items={item.people.map((user) => user.reference)} variant="stack" />
				)}
				<span className="min-w-16 text-right text-xs text-muted-foreground tabular-nums">
					{when}
				</span>
			</ItemActions>
		</Item>
	);
}

function groupByDay(items: ActivityWorkLogItem[]): { day: Date; items: ActivityWorkLogItem[] }[] {
	const groups: { day: Date; items: ActivityWorkLogItem[] }[] = [];
	for (const item of items) {
		const last = groups.at(-1);
		if (last && isSameDay(last.day, item.lastOccurredAt)) {
			last.items.push(item);
		} else {
			groups.push({ day: startOfDay(item.lastOccurredAt), items: [item] });
		}
	}
	return groups;
}

function dayLabel(day: Date, today: Date): string {
	if (isSameDay(day, today)) {
		return "Today";
	}
	if (isSameDay(day, subDays(today, 1))) {
		return "Yesterday";
	}
	return formatWeekdayDay(day, today);
}
