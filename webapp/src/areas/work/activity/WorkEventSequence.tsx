import type { ReactElement } from "react";

import type { ActivityKind, ActivityWorkEvent, UserInfo } from "@/api/types.gen";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { FOCUS_RING } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { getInitials } from "@/lib/avatar";
import { durationBetween, formatUtcShortDay, formatZonedDayTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { CountChip } from "./ActionChip";
import { ACTIVITY_KIND_DEFS, UNKNOWN_ACTIVITY_KIND_DEF } from "./activity-kind-defs";
import { ACTIVITY_TONES } from "./activity-tones";
import type { ActivityWorkLogItem } from "./ActivityWorkLog";

interface WorkEventView {
	providerType: ProviderType;
	renderEvents: (props: {
		workId: number;
		reference: string;
		lastOccurredAt: Date;
	}) => ReactElement;
}

export type WorkEventsState = PanelState<{ rows: readonly ActivityWorkEvent[] } & MorePages>;

export function WorkspaceWorkHandoffs({
	items,
	...view
}: WorkEventView & {
	items: readonly ActivityWorkLogItem[];
}) {
	const shown = items.filter(({ work }) => work?.id !== undefined).slice(0, 3);
	if (shown.length === 0) {
		return null;
	}
	return (
		<div className="space-y-2">
			<p className="text-sm text-muted-foreground">
				Each line runs from the first to the last recorded event for that work. A merge or close
				counts for the author.
			</p>
			<div className="divide-y rounded-lg border" aria-label="Shared work timeline" role="group">
				{shown.map((item) => (
					<WorkEventSequence key={item.id} item={item} {...view} />
				))}
			</div>
		</div>
	);
}

function WorkEventSequence({
	item,
	...view
}: WorkEventView & {
	item: ActivityWorkLogItem;
}) {
	const { work } = item;
	if (work?.id === undefined) {
		return null;
	}
	const reference = workReference(view.providerType, work);
	return (
		<div className="grid gap-x-3 px-3 py-2 sm:grid-cols-[13rem_minmax(0,1fr)]">
			<div className="flex flex-col gap-1 py-1 text-sm font-medium">
				{work.htmlUrl === undefined ? (
					<span>
						{reference} · {work.title}
					</span>
				) : (
					<InlineLink size="sm" href={work.htmlUrl} external>
						{reference} · {work.title}
					</InlineLink>
				)}
			</div>
			{view.renderEvents({ workId: work.id, reference, lastOccurredAt: item.lastOccurredAt })}
		</div>
	);
}

export function WorkEvents({
	reference,
	lastOccurredAt,
	providerType,
	personLink,
	state,
}: {
	reference: string;
	lastOccurredAt: Date;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
	state: WorkEventsState;
}) {
	if (state.status === "loading") {
		return <Skeleton className="h-12 w-full" role="status" aria-label="Loading work events" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load work events"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { rows } = state;
	const last = state.hasMore ? lastOccurredAt : (rows.at(-1)?.occurredAt ?? lastOccurredAt);
	return (
		<>
			{state.refreshFailure && (
				<div className="col-span-full">
					<QueryErrorAlert title="We could not refresh work events" {...state.refreshFailure} />
				</div>
			)}
			{rows.length === 0 ? (
				<p className="text-sm text-muted-foreground">No visible events in this range.</p>
			) : (
				<EventMarks events={rows} lastOccurredAt={last} providerType={providerType} />
			)}
			{rows.length > 0 && (
				<details className="col-span-full space-y-3">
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
								<WorkEventChip kind={kind} providerType={providerType} />
							</li>
						))}
					</ol>
					<LoadMore
						loadOnPress
						items="more events"
						hasMore={state.hasMore}
						isLoadingMore={state.isLoadingMore}
						isRefreshing={state.isRefreshing}
						loadMoreError={state.loadMoreError}
						onLoadMore={state.onLoadMore}
					/>
				</details>
			)}
		</>
	);
}

function WorkEventChip({ kind, providerType }: { kind: ActivityKind; providerType: ProviderType }) {
	const definition = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	const phrase = definition.chip === "count" ? definition.noun(providerType).one : definition.label;
	return (
		<CountChip icon={definition.icon(providerType)} tone={definition.tone} phrase={phrase}>
			{phrase}
		</CountChip>
	);
}

function EventMarks({
	events,
	lastOccurredAt,
	providerType,
}: {
	events: readonly ActivityWorkEvent[];
	lastOccurredAt: Date;
	providerType: ProviderType;
}) {
	const first = events[0]?.occurredAt;
	if (first === undefined) {
		return null;
	}
	const start = first.getTime();
	const length = Math.max(0, lastOccurredAt.getTime() - start);
	const lanes: number[] = [];
	const marks = events.slice(0, 6).map((event) => {
		const offset = length === 0 ? 0 : Math.min(1, (event.occurredAt.getTime() - start) / length);
		const free = lanes.findIndex((last) => offset - last >= 0.17);
		const lane = free === -1 ? lanes.length : free;
		lanes[lane] = offset;
		return { event, offset, lane };
	});
	return (
		<div className="flex items-start gap-5 py-3" aria-hidden>
			<div className="min-w-0 flex-1 px-4">
				<div
					className="relative h-(--track-height) border-t border-border"
					style={{ "--track-height": `${lanes.length * 22 + 7}px` }}
				>
					{marks.map(({ event, offset, lane }) => {
						const definition = definitionFor(
							ACTIVITY_KIND_DEFS,
							event.kind,
							UNKNOWN_ACTIVITY_KIND_DEF,
						);
						const Icon = definition.icon(providerType);
						const description = `${definition.label} · ${event.person.name}`;
						return (
							<div
								key={event.id}
								className="absolute -top-1 left-(--event-offset)"
								style={{ "--event-offset": `${offset * 100}%` }}
								title={description}
							>
								<span className="block size-2 -translate-x-1/2 rounded-full bg-current" />
								<span
									className="absolute top-(--event-lane) left-0 flex -translate-x-1/2 items-center gap-1 rounded bg-background px-0.5 text-xs font-medium tabular-nums"
									style={{ "--event-lane": `${lane * 22 + 8}px` }}
								>
									<Icon size={14} className={ACTIVITY_TONES[definition.tone].text} />
									{getInitials(event.person.name, event.person.login)}
								</span>
							</div>
						);
					})}
				</div>
				{events.length > marks.length && (
					<span className="text-xs text-muted-foreground">First {marks.length} events shown</span>
				)}
			</div>
			<span className="shrink-0 text-right text-xs text-muted-foreground tabular-nums">
				<time dateTime={first.toISOString()}>{formatUtcShortDay(first)}</time> ·{" "}
				{durationBetween(first, lastOccurredAt)}
			</span>
		</div>
	);
}
