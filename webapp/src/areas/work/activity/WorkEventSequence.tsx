import { useInfiniteQuery } from "@tanstack/react-query";
import { useState, type ReactElement } from "react";

import { getActivityWorkEventsQueryKey } from "@/api/@tanstack/react-query.gen";
import { getActivityWorkEvents } from "@/api/sdk.gen";
import type { UserInfo } from "@/api/types.gen";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FOCUS_RING } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatZonedDayTime } from "@/lib/dates";
import { readRetry } from "@/lib/panel-state";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ActivityScope } from "../hooks/use-activity";
import { ActionChip } from "./ActionChip";
import { periodQuery } from "./activity-period";
import type { ActivityWorkLogItem } from "./ActivityWorkLog";

export function WorkEventSequence({
	item,
	scope,
	providerType,
	personLink,
}: {
	item: ActivityWorkLogItem;
	scope: ActivityScope;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
}) {
	const [open, setOpen] = useState(false);
	const work = item.work;
	if (work?.id === undefined) {
		return null;
	}
	return (
		<details
			open={open}
			onToggle={(event) => setOpen(event.currentTarget.open)}
			className="space-y-3 rounded-md border p-3"
		>
			<summary className={`cursor-pointer rounded-sm text-sm font-medium ${FOCUS_RING}`}>
				{workReference(providerType, work)} · {work.title}
			</summary>
			{open && (
				<WorkEvents
					workId={work.id}
					scope={scope}
					providerType={providerType}
					personLink={personLink}
				/>
			)}
			{work.htmlUrl !== undefined && (
				<InlineLink className="text-sm" href={work.htmlUrl} external>
					Open work at source
				</InlineLink>
			)}
		</details>
	);
}

function WorkEvents({
	workId,
	scope,
	providerType,
	personLink,
}: {
	workId: number;
	scope: ActivityScope;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
}) {
	const path = { workspaceSlug: scope.workspaceSlug, workId };
	const query = {
		...periodQuery(scope.period),
		team: scope.team,
		repo: scope.repo && [...scope.repo],
	};
	const queryKey = getActivityWorkEventsQueryKey({ path, query });
	const events = useInfiniteQuery({
		queryKey,
		initialPageParam: 0,
		queryFn: async ({ pageParam, signal }) =>
			(
				await getActivityWorkEvents({
					path,
					query: { ...query, page: pageParam },
					signal,
					throwOnError: true,
				})
			).data,
		getNextPageParam: (last) => last.nextPage,
	});
	useQueryReadRefusal(queryKey, events.isError, events.error);
	if (events.isPending) {
		return <Skeleton className="h-12 w-full" aria-label="Loading work events" />;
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
	const rows = events.data?.pages.flatMap((page) => page.events) ?? [];
	return (
		<div className="space-y-3">
			{rows.length === 0 ? (
				<p className="text-sm text-muted-foreground">No visible events in this range.</p>
			) : (
				<ol className="divide-y border-l pl-3">
					{rows.map(({ id, occurredAt, kind, person }) => (
						<li key={id} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2 text-sm">
							<time
								className="text-muted-foreground tabular-nums"
								dateTime={occurredAt.toISOString()}
							>
								{formatZonedDayTime(occurredAt, "UTC")} UTC
							</time>
							<InlineLink render={personLink(person)}>{person.name}</InlineLink>
							<ActionChip action={{ kind, count: 1 }} providerType={providerType} display="work" />
						</li>
					))}
				</ol>
			)}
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
		</div>
	);
}
