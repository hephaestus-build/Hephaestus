import { startOfDay } from "date-fns";
import type { ReactElement } from "react";
import { formatNumber } from "@/lib/numbers";

import type { ActivityKind, ActivityWorkEvent, UserInfo } from "@/api/types.gen";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";

import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

import { formatDate, formatTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import type { ProviderType } from "@/lib/provider/provider-terms";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { CountChip } from "./ActionChip";
import { ACTIVITY_KIND_DEFS, UNKNOWN_ACTIVITY_KIND_DEF } from "./activity-kind-defs";

export type WorkEventsState = PanelState<{ rows: readonly ActivityWorkEvent[] } & MorePages>;

export function WorkEvents({
	reference,
	providerType,
	personLink,
	state,
}: {
	reference: string;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
	state: WorkEventsState;
}) {
	if (state.status === "loading") {
		return <Skeleton className="h-12 w-full" role="status" aria-label="Loading work events…" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="Couldn’t load work events"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { rows } = state;
	return (
		<>
			{state.refreshFailure && (
				<div className="col-span-full">
					<QueryErrorAlert title="Couldn’t refresh work events" {...state.refreshFailure} />
				</div>
			)}
			{rows.length === 0 && (
				<p className="text-sm text-muted-foreground">No visible events in this period</p>
			)}
			{rows.length > 0 && (
				<div className="space-y-3">
					<ol className="min-w-0 divide-y border-l pl-3" aria-label={`Events for ${reference}`}>
						{eventGroups(rows).map(
							({ first: { person, kind, id, occurredAt }, last, count, startsDay }) => {
								const start = formatTime(occurredAt);
								const end = formatTime(last);
								return (
									<li key={id} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2 text-sm">
										{startsDay && (
											<time
												dateTime={occurredAt.toISOString()}
												className="basis-full text-xs font-medium text-muted-foreground"
											>
												{formatDate(occurredAt)}
											</time>
										)}
										<InlineLink render={personLink(person)}>{person.name}</InlineLink>
										<WorkEventChip kind={kind} providerType={providerType} count={count} />
										<span className="ml-auto text-xs text-muted-foreground tabular-nums">
											<time dateTime={occurredAt.toISOString()}>{start}</time>
											{end !== start && (
												<>
													{" "}
													to <time dateTime={last.toISOString()}>{end}</time>
												</>
											)}
										</span>
									</li>
								);
							},
						)}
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
				</div>
			)}
		</>
	);
}

function WorkEventChip({
	kind,
	providerType,
	count,
}: {
	kind: ActivityKind;
	providerType: ProviderType;
	count: number;
}) {
	const definition = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	const noun = definition.noun(providerType);
	const single = definition.chip === "count" ? noun.one : definition.label;
	const phrase = count > 1 ? `${formatNumber(count)} ${noun.many}` : single;
	return (
		<CountChip icon={definition.icon(providerType)} tone={definition.tone} phrase={phrase}>
			{phrase}
		</CountChip>
	);
}

// The server pages events oldest first. Group after paging so one person's comments across
// a page boundary join the same local day.
function eventGroups(rows: readonly ActivityWorkEvent[]) {
	const groups = new Map<
		string,
		{ first: ActivityWorkEvent; last: Date; count: number; startsDay: boolean }
	>();
	let previousDay: number | undefined;
	for (const event of rows) {
		const day = startOfDay(event.occurredAt).getTime();
		const key = `${day}:${event.person.id}:${event.kind}`;
		const group = groups.get(key);
		if (group) {
			group.count += 1;
			group.last = event.occurredAt;
		} else {
			groups.set(key, {
				first: event,
				last: event.occurredAt,
				count: 1,
				startsDay: previousDay !== day,
			});
		}
		previousDay = day;
	}
	return [...groups.values()];
}
