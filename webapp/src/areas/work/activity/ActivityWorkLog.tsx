import { isSameDay, startOfDay, subDays } from "date-fns";
import { type ReactElement, type ReactNode, useId } from "react";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";

import { cn } from "cn";
import type { ActivityWork, RepositoryInfo, UserInfo, WorkItem } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { SectionLabel } from "@/components/patterns/page/SectionLabel";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { formatTime, formatWeekdayDay } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { ActionChips } from "./ActionChip";
import { goneWork, workOf } from "./activity-kind-defs";
import { ActivityEmpty } from "./ActivityEmpty";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { PeopleStack } from "./PeopleStack";
import { goneWorkVisual, workStateVisual } from "./work-state-defs";

/** The work facts a timeline renders; public reads need no account or review metadata. */
export type ActivityWorkLogItem = Pick<ActivityWork, "id" | "actions" | "lastOccurredAt"> & {
	work?: Pick<WorkItem, "type" | "state" | "isDraft" | "number" | "title" | "htmlUrl"> & {
		id?: number;
		repository?: Pick<RepositoryInfo, "name">;
		author?: Pick<UserInfo, "login" | "name">;
	};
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
 * or several people's, whose rows show who did it.
 */
export type WorkLogSubject = { people: "one"; login: string | undefined } | { people: "several" };

export interface ActivityWorkLogProps {
	collapseEarlier?: boolean;
	workEvents?: (item: ActivityWorkLogItem) => ReactNode;
	state: ActivityWorkLogState;
	providerType: ProviderType;
	subject: WorkLogSubject;
	feedbackLink?: (workId: number) => ReactElement | undefined;
	personLink?: (person: UserInfo) => ReactElement;
}

const SKELETON_ROWS = 4;

/**
 * What happened, one row per pull request or issue rather than per event — forty comments on one
 * pull request are one row with "40" — newest first and grouped by the local day of the latest
 * event. Each row leads with the work and opens it on the provider.
 */
export function ActivityWorkLog({
	collapseEarlier = false,
	workEvents,
	state,
	providerType,
	subject,
	feedbackLink,
	personLink,
}: ActivityWorkLogProps) {
	const nowMs = useNow();
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="Couldn’t load activity"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<div aria-busy="true">
				<span className="sr-only">Loading activity…</span>
				<div aria-hidden className="space-y-2">
					<Skeleton className="h-4 w-24" />
					<WorkLogRowsSkeleton rows={SKELETON_ROWS} />
				</div>
			</div>
		);
	}
	// The work already read stays, but a reader must know it may be out of date.
	const refreshAlert =
		state.refreshFailure === undefined ? undefined : (
			<QueryErrorAlert
				error={state.refreshFailure.error}
				title="Couldn’t refresh activity"
				pending={state.refreshFailure.pending}
				onRetry={state.refreshFailure.onRetry}
			/>
		);
	if (state.items.length === 0) {
		return (
			<div className="space-y-6">
				{refreshAlert}
				<ActivityEmpty providerType={providerType} syncing={state.syncing} />
			</div>
		);
	}
	const today = new Date(nowMs);
	const groups = groupByDay(state.items);
	const yesterday = subDays(startOfDay(today), 1);
	const firstEarlier = collapseEarlier ? groups.findIndex(({ day }) => day < yesterday) : -1;
	const visible = firstEarlier === -1 ? groups.length : firstEarlier;
	const rows = groups.map(({ day, items }) => (
		<DayGroup key={day.getTime()} label={dayLabel(day, today)}>
			{items.map((item) => (
				<WorkLogRow
					key={item.id}
					details={
						!state.stale &&
						(item.people?.length ?? 0) > 1 &&
						item.work?.id !== undefined &&
						workEvents
							? workEvents(item)
							: undefined
					}
					item={item}
					providerType={providerType}
					subject={subject}
					personLink={personLink}
					feedbackLink={item.work?.id === undefined ? undefined : feedbackLink?.(item.work.id)}
					when={
						<time dateTime={item.lastOccurredAt.toISOString()}>
							{formatTime(item.lastOccurredAt)}
						</time>
					}
				/>
			))}
		</DayGroup>
	));
	const more = (
		<>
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
		</>
	);
	return (
		<div
			aria-busy={state.stale || state.isLoadingMore || undefined}
			className="space-y-6"
			data-stale={state.stale}
		>
			{refreshAlert}
			{rows.slice(0, visible)}
			{firstEarlier !== -1 || (collapseEarlier && state.hasMore) ? (
				<Collapsible>
					<CollapsibleSummary>Show earlier</CollapsibleSummary>
					<CollapsibleContent className="space-y-6 pt-3">
						{rows.slice(visible)}
						{more}
					</CollapsibleContent>
				</Collapsible>
			) : (
				more
			)}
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

/** One pull request or issue: its link and place, what happened on it, whose work that was, and when. */
export function WorkLogRow({
	details,
	item,
	providerType,
	subject,
	when,
	feedbackLink,
	personLink,
}: {
	item: ActivityWorkLogItem;
	providerType: ProviderType;
	subject: WorkLogSubject;
	when: ReactNode;
	details?: ReactNode;
	feedbackLink?: ReactElement;
	personLink?: (person: UserInfo) => ReactElement;
}) {
	const { work } = item;
	const kinds = item.actions.map((action) => action.kind);
	const state = work
		? workStateVisual(work, providerType)
		: goneWorkVisual(workOf(kinds), providerType);
	const author =
		work?.author && (subject.people === "several" || work.author.login !== subject.login)
			? `by ${work.author.name}`
			: undefined;
	const row = <Item render={<li />} variant="row" size="sm" className="relative items-start" />;
	const content = (
		<>
			<ItemMedia className={cn("mt-0.5", state.colorClass)}>
				<state.icon size={16} aria-label={state.label} />
			</ItemMedia>
			<ItemContent className="min-w-0 basis-56 gap-1">
				<ItemTitle className="w-full min-w-0 font-medium">
					{work ? (
						<InlineLink href={work.htmlUrl} external className="relative z-10 min-w-0 break-words">
							{work.title}
						</InlineLink>
					) : (
						<span className="text-muted-foreground">{goneWork(kinds, providerType)}</span>
					)}
				</ItemTitle>
				{work && (
					<ItemDescription className="text-xs">
						<MetaRow captions={[workReference(providerType, work), author]} />
					</ItemDescription>
				)}
			</ItemContent>
			<ItemActions className="flex-wrap gap-x-4 gap-y-2">
				{feedbackLink}
				<ActionChips actions={item.actions} providerType={providerType} display="work" />
				{subject.people === "several" && item.people !== undefined && item.people.length > 0 && (
					<div className="relative z-10">
						<PeopleStack
							people={item.people.map((user) => ({ user }))}
							personLink={personLink}
							providerType={providerType}
							aria-label={item.people.length > 1 ? "Collaboration" : "People"}
						/>
					</div>
				)}
				<span className="min-w-16 text-right text-xs text-muted-foreground tabular-nums">
					{when}
				</span>
				{details != null && work && (
					<CollapsibleSummary className="after:absolute after:inset-0">
						<span className="sr-only">Events for {workReference(providerType, work)}</span>
					</CollapsibleSummary>
				)}
			</ItemActions>
		</>
	);
	return details == null ? (
		<Item render={<li />} variant="row" size="sm" className="items-start">
			{content}
		</Item>
	) : (
		<Collapsible render={row}>
			{content}
			<CollapsibleContent className="relative z-10 grid min-w-0 basis-full gap-3 py-2">
				{details}
			</CollapsibleContent>
		</Collapsible>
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
