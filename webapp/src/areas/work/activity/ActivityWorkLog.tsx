import { isSameDay, startOfDay, subDays } from "date-fns";
import { type ReactNode, useId, useState } from "react";
import { LinkedWorkAction } from "@/areas/work/items/LinkedWorkAction";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { Source } from "@/integrations/items/grammar";
import { groupCount } from "@/integrations/items/phrasing";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import type { ReferencedWork } from "@/integrations/items/work-reference";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import type { ActivityPeriod } from "./activity-period";
import { memberActivity, type PlaceActivity, type TimelineColumn } from "./activity-timeline";
import { ActivityTimeline, ActivityTimelineRow } from "./ActivityTimeline";
import { toolOptions } from "./ActivityToolFilter";
import { SourceActivityRow, type SourceActivity } from "./SourceActivityRow";
import type { TimelineRow } from "./timeline-events";

import type { ActivityWork, UserInfo } from "@/api/types.gen";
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
import { formatDayTime, formatTime, formatWeekdayDay } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { ActionChips } from "./ActionChip";
import { useActivityGrammar } from "./activity-grammar";
import { goneWork, requestNoun } from "./activity-kind-defs";
import { ActivityEmpty } from "./ActivityEmpty";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { WorkRowContent } from "./WorkRowContent";

/** The work facts a timeline renders; public reads need no account or review metadata. */
export type ActivityWorkLogItem = Pick<
	ActivityWork,
	"id" | "actions" | "lastOccurredAt" | "itemId"
> & {
	work?: ReferencedWork;
	people?: UserInfo[];
};

/**
 * A work log once its first page is in: the work loaded so far, the paging, whether it is the
 * previous range's standing in while the range just chosen loads. A supplied `copy` offers the whole
 * range as text; without it, the region offers no copy action.
 */
export type ActivityWorkLogState = PanelState<
	(
		| {
				period: ActivityPeriod;
				workspaceSlug: string;
				items: TimelineRow["item"][];
				sourceItems?: readonly SourceActivity[];
		  }
		| { period?: undefined; items: ActivityWorkLogItem[] }
	) & {
		stale: boolean;
		copy?: CopyWorkActionProps;
		/** A sync is running, so an empty list may not stay empty. */
		syncing?: boolean;
	} & MorePages
>;

export type MemberWorkLogState = Exclude<
	ActivityWorkLogState,
	{ status: "ready"; period?: undefined }
>;

export type WorkLogSubject = { people: "one" | "you"; userId?: number } | { people: "several" };

export interface ActivityWorkLogProps {
	state: ActivityWorkLogState;
	subject: WorkLogSubject;
}

const eventHeadings = {
	you: "Your latest activity",
	one: "Latest activity",
	several: "Latest event",
};

const SKELETON_ROWS = 4;

/** Members see work by place. Public reads group work by the local day of its latest activity. */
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
	const sourceItems = state.period ? (state.sourceItems ?? []) : [];
	const empty = state.items.length === 0 && sourceItems.length === 0;
	if (empty && !state.hasMore) {
		return (
			<div className="space-y-6">
				{refreshAlert}
				<ActivityEmpty syncing={state.syncing} />
			</div>
		);
	}
	const today = new Date(nowMs);
	const timeline =
		!empty && state.period && !state.stale
			? {
					...memberActivity(state.items, state.period, today, sourceItems),
					workspaceSlug: state.workspaceSlug,
				}
			: undefined;
	const origins = new Map(
		timeline?.places.flatMap(({ place, origin }) => {
			const source = place?.origin ?? origin;
			return source ? [[source.sourceKey, source] as const] : [];
		}),
	);
	const labels = new Map(
		toolOptions([...origins.values()]).map((option) => [option.value, option.source]),
	);
	return (
		<div
			aria-busy={state.stale || state.isLoadingMore || undefined}
			className="space-y-6"
			data-stale={state.stale}
		>
			{refreshAlert}
			<ItemScope
				items={[
					...(timeline ? [] : workLogReferences(state.items)),

					...(timeline?.places.flatMap((group) => (group.place ? [group.place] : [])) ?? []),
				]}
			>
				{timeline && state.hasMore && (
					<p className="text-sm text-muted-foreground">
						Counts include only the items loaded so far. Show earlier activity to load more.
					</p>
				)}
				{timeline ? (
					<ActivityTimeline columns={timeline.columns} eventHeading={eventHeadings[subject.people]}>
						{timeline.places.map((group) => (
							<PlaceGroup
								key={group.key}
								group={group}
								labels={labels}
								today={today}
								subject={subject}
								workspaceSlug={timeline.workspaceSlug}
								columns={timeline.columns}
								partial={state.hasMore}
							/>
						))}
					</ActivityTimeline>
				) : (
					groupByDay(state.items).map(({ day, items }) => (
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
					))
				)}
			</ItemScope>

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

const INITIAL_ITEMS = 5;

function PlaceGroup({
	group: { items, place, origin },
	labels,
	workspaceSlug,
	columns,
	partial,
	subject,
	today,
}: {
	group: PlaceActivity;
	labels: ReadonlyMap<string, Source>;
	workspaceSlug: string;
	columns: TimelineColumn[];
	partial: boolean;
	subject: WorkLogSubject;
	today: Date;
}) {
	const labelId = useId();
	const [all, setAll] = useState(false);
	const shown = all ? items : items.slice(0, INITIAL_ITEMS);
	const frame = { columns, today, workspaceSlug, inPlace: place !== undefined };
	const source = labels.get(place?.origin.sourceKey ?? origin?.sourceKey ?? "");
	return (
		<div data-agent-hidden className="min-w-0 border-b last:border-b-0">
			<div className="flex min-h-8 flex-wrap items-center gap-x-3 gap-y-0.5 border-b bg-muted/50 px-3 py-1">
				<SectionLabel
					id={labelId}
					className="flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5 text-xs font-normal text-foreground"
				>
					{source ? <SourceLabel source={source} /> : "Other activity"}
					{place && (
						<>
							<span className="text-muted-foreground">{place.noun.one}</span>
							<ItemReference to={place} level="named" quiet textOnly />
						</>
					)}
				</SectionLabel>
				{source && (
					<span className="text-xs text-muted-foreground">
						{groupCount(
							items.flatMap((item) => {
								if ("reference" in item) {
									return [item.reference];
								}
								return item.work ? [item.work.reference] : [];
							}),
						)}
						{partial && " loaded"}
					</span>
				)}
				{items.length > INITIAL_ITEMS && (
					<Button variant="ghost" size="xs" className="ms-auto" onClick={() => setAll(!all)}>
						{all ? "Show fewer" : `Show all ${formatNumber(items.length)}`}
					</Button>
				)}
			</div>
			<ItemScope
				items={items.flatMap((item) =>
					"reference" in item
						? [
								item.reference,
								...(item.author ? [item.author] : []),
								...item.occurrences.flatMap((event) => (event.actor ? [event.actor] : [])),
							]
						: [
								...workLogReferences([item]),
								...item.people.map((person) => person.reference),
								...(item.latestActor ? [item.latestActor] : []),
							],
				)}
			>
				<ol className="divide-y" aria-labelledby={labelId}>
					{shown.map((item) => {
						if ("reference" in item) {
							return <SourceActivityRow key={item.itemId} item={item} {...frame} />;
						}
						if (isVisibleReference(item.work?.reference)) {
							return (
								<ActivityTimelineRow
									key={item.id}
									subjectId={subject.people === "several" ? undefined : subject.userId}
									personSource={
										subject.people === "several" && isAvailableReference(item.work.reference)
											? item.work.reference.origin.sourceKey
											: undefined
									}
									item={item}
									{...frame}
								/>
							);
						}
						return (
							<WorkLogRow
								key={item.id}
								item={item}
								subject={subject}
								when={
									<time dateTime={item.lastOccurredAt.toISOString()}>
										{formatDayTime(item.lastOccurredAt, today)}
									</time>
								}
								linkedWork={<LinkedWorkAction item={item} />}
							/>
						);
					})}
				</ol>
			</ItemScope>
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

/** The people credited for the item need not have performed each action. */
export function WorkLogRow({
	item,
	subject,
	when,
	linkedWork,
}: {
	item: ActivityWorkLogItem;
	subject: WorkLogSubject;
	when: ReactNode;
	linkedWork?: ReactNode;
}) {
	const { work } = item;
	const provider = isVisibleReference(work?.reference) ? work.reference.origin.provider : undefined;
	const grammar = useActivityGrammar(provider);
	const actions = <ActionChips actions={item.actions} display="work" provider={provider} />;
	return (
		<Item data-agent-hidden render={<li />} variant="row" size="sm" className="items-start">
			<ItemContent className="min-w-[min(100%,24rem)] gap-1">
				{work ? (
					<WorkRowContent itemId={item.itemId} work={work} captions={[actions]} />
				) : (
					<>
						<ItemTitle className="text-muted-foreground">
							{goneWork(
								item.actions.map((action) => action.kind),
								requestNoun(grammar),
							)}
						</ItemTitle>
						<ItemDescription>{actions}</ItemDescription>
					</>
				)}
			</ItemContent>
			<ItemActions className="flex-wrap gap-x-4 gap-y-2">
				{linkedWork}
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
