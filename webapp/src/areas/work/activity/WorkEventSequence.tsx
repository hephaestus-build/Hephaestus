import { useInfiniteQuery } from "@tanstack/react-query";
import type { ReactElement } from "react";

import { getActivityWorkEventsInfiniteOptions } from "@/api/@tanstack/react-query/getActivityWorkEvents.gen";
import type { ActivityWorkEvent, UserInfo } from "@/api/types.gen";
import type { ActivityScope } from "@/areas/work/hooks/use-activity";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FOCUS_RING } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { DATE_LOCALE, formatZonedDayTime } from "@/lib/dates";
import { readRetry } from "@/lib/panel-state";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { ActionChip } from "./ActionChip";
import { ACTIVITY_KIND_DEFS } from "./activity-kind-defs";
import { periodQuery } from "./activity-period";
import { ACTIVITY_TONES } from "./activity-tones";
import type { ActivityWorkLogItem } from "./ActivityWorkLog";

const axisTime = new Intl.DateTimeFormat(DATE_LOCALE, {
	month: "short",
	day: "numeric",
	hour: "2-digit",
	minute: "2-digit",
	hourCycle: "h23",
	timeZone: "UTC",
});

type WorkEventView = {
	scope: ActivityScope;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
};

export function WorkspaceWorkHandoffs({
	items,
	...view
}: WorkEventView & {
	items: readonly ActivityWorkLogItem[];
}) {
	const shown = items.filter(({ work }) => work?.id !== undefined).slice(0, 3);
	if (shown.length === 0) return null;
	const from = Math.min(
		...shown.map(({ work, lastOccurredAt }) => (work?.createdAt ?? lastOccurredAt).getTime()),
	);
	const to = Math.max(
		from + 60_000,
		...shown.map(({ lastOccurredAt }) => lastOccurredAt.getTime()),
	);
	const axis = { from, to };
	return (
		<div className="space-y-2">
			<p className="text-sm text-muted-foreground">
				Up to three recent pieces of shared work. Times are in UTC.
			</p>
			<div
				className="overflow-x-auto rounded-lg border"
				aria-label="Shared work timeline"
				role="group"
			>
				<div className="min-w-[44rem] divide-y">
					<div
						className="grid grid-cols-[13rem_1fr] items-end gap-3 px-3 py-2 text-xs text-muted-foreground"
						aria-hidden
					>
						<span>Work</span>
						<div className="mx-16 flex justify-between gap-2">
							{[from, (from + to) / 2, to].map((time) => (
								<span key={time}>{axisTime.format(time)}</span>
							))}
						</div>
					</div>
					{shown.map((item) => (
						<WorkEventSequence key={item.id} item={item} axis={axis} {...view} />
					))}
				</div>
			</div>
			<p className="text-xs text-muted-foreground">
				A merge or close counts for the author. Open Events for every recorded action.
			</p>
		</div>
	);
}

function WorkEventSequence({
	item,
	axis,
	...view
}: WorkEventView & {
	item: ActivityWorkLogItem;
	axis: { from: number; to: number };
}) {
	const { work } = item;
	if (work?.id === undefined) return null;
	const reference = workReference(view.providerType, work);
	return (
		<div className="grid grid-cols-[13rem_1fr] gap-x-3 px-3 py-2">
			<div className="flex flex-col gap-1 py-1 text-sm font-medium">
				{work.htmlUrl !== undefined ? (
					<InlineLink size="sm" href={work.htmlUrl} external>
						{reference} · {work.title}
					</InlineLink>
				) : (
					<span>
						{reference} · {work.title}
					</span>
				)}
			</div>
			<WorkEvents workId={work.id} reference={reference} axis={axis} {...view} />
		</div>
	);
}

function WorkEvents({
	workId,
	reference,
	axis,
	scope,
	providerType,
	personLink,
}: WorkEventView & {
	workId: number;
	reference: string;
	axis: { from: number; to: number };
}) {
	const path = { workspaceSlug: scope.workspaceSlug, workId };
	const query = {
		...periodQuery(scope.period),
		team: scope.team,
		repo: scope.repo && [...scope.repo],
	};
	const options = getActivityWorkEventsInfiniteOptions({ path, query });
	const events = useInfiniteQuery({
		...options,
		initialPageParam: 0,
		getNextPageParam: (last) => last.nextPage,
	});
	useQueryReadRefusal(options.queryKey, events.isError, events.error);
	if (events.isPending) {
		return <Skeleton className="h-12 w-full" role="status" aria-label="Loading work events" />;
	}
	if (events.isError && !events.isFetchNextPageError) {
		return (
			<QueryErrorAlert
				error={events.error}
				title="We could not load work events"
				{...readRetry(events)}
			/>
		);
	}
	const rows = events.data.pages.flatMap((page) => page.events);
	return (
		<>
			{rows.length === 0 ? (
				<p className="text-sm text-muted-foreground">No visible events in this range.</p>
			) : (
				<EventMarks events={rows} axis={axis} providerType={providerType} />
			)}
			{rows.length > 0 && (
				<details className="col-span-2 space-y-3">
					<summary className={`w-fit cursor-pointer rounded-sm text-sm font-medium ${FOCUS_RING}`}>
						Events for {reference}
					</summary>
					<ol
						className="max-w-[calc(100vw-3.5rem)] divide-y border-l pl-3"
						aria-label={`Events for ${reference}`}
					>
						{rows.map(({ id, occurredAt, kind, person }) => (
							<li key={id} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2 text-sm">
								<time
									className="text-muted-foreground tabular-nums"
									dateTime={occurredAt.toISOString()}
								>
									{formatZonedDayTime(occurredAt, "UTC")} UTC
								</time>
								<InlineLink render={personLink(person)}>{person.name}</InlineLink>
								<ActionChip
									action={{ kind, count: 1 }}
									providerType={providerType}
									display="work"
								/>
							</li>
						))}
					</ol>
					<LoadMore
						loadOnPress
						items="more events"
						hasMore={events.hasNextPage}
						isLoadingMore={events.isFetchingNextPage}
						loadMoreError={events.isFetchNextPageError ? events.error : undefined}
						onLoadMore={() => {
							void events.fetchNextPage();
						}}
					/>
				</details>
			)}
		</>
	);
}

function EventMarks({
	events,
	axis,
	providerType,
}: {
	events: readonly ActivityWorkEvent[];
	axis: { from: number; to: number };
	providerType: ProviderType;
}) {
	const lanes: number[] = [];
	const marks = events.slice(0, 6).map((event) => {
		const offset = Math.min(
			1,
			Math.max(0, (event.occurredAt.getTime() - axis.from) / (axis.to - axis.from)),
		);
		const free = lanes.findIndex((last) => offset - last >= 0.24);
		const lane = free === -1 ? lanes.length : free;
		lanes[lane] = offset;
		return { event, offset, lane };
	});
	return (
		<div className="py-2" aria-hidden>
			<div
				className="relative mx-16 border-t border-border"
				style={{ height: `${lanes.length * 22 + 7}px` }}
			>
				{marks.map(({ event, offset, lane }) => {
					const definition = ACTIVITY_KIND_DEFS[event.kind];
					const label = definition.label;
					const Icon = definition.icon(providerType);
					return (
						<div
							key={event.id}
							className="absolute flex -translate-x-1/2 items-center gap-1 rounded-sm bg-background px-1 text-xs whitespace-nowrap"
							style={{ left: `${offset * 100}%`, top: `${lane * 22 + 4}px` }}
							title={`${label} · ${event.person.name}`}
						>
							<Icon size={14} className={ACTIVITY_TONES[definition.tone].text} />
							<span>
								{label} · {event.person.name.split(" ")[0]}
							</span>
						</div>
					);
				})}
			</div>
			{events.length > marks.length && (
				<span className="text-xs text-muted-foreground">First {marks.length} events shown</span>
			)}
		</div>
	);
}
