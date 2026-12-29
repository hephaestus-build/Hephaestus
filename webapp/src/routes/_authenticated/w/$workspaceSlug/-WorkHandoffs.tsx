import { useInfiniteQuery } from "@tanstack/react-query";
import type { ComponentProps, ReactElement } from "react";
import type { ActivityWorkLogItem } from "@/areas/work/activity/ActivityWorkLog";

import { getActivityWorkEventsInfiniteOptions } from "@/api/@tanstack/react-query/getActivityWorkEvents.gen";
import type { UserInfo } from "@/api/types.gen";
import { periodQuery } from "@/areas/work/activity/activity-period";
import { WorkEvents } from "@/areas/work/activity/WorkEventSequence";
import type { ActivityScope } from "@/areas/work/hooks/use-activity";
import { type ProviderType, workReference } from "@/lib/provider/provider-terms";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface WorkHandoffsProps {
	item: ActivityWorkLogItem;
	scope: ActivityScope;
	providerType: ProviderType;
	personLink: (person: UserInfo) => ReactElement;
}

export function WorkspaceWorkHandoffs({ item, ...reads }: WorkHandoffsProps) {
	const { work } = item;
	if (work?.id === undefined) {
		return null;
	}
	const reference = workReference(reads.providerType, work);
	return <ReadWorkEvents {...reads} workId={work.id} reference={reference} />;
}
function ReadWorkEvents({
	workId,
	scope,
	...view
}: Omit<ComponentProps<typeof WorkEvents>, "state"> & {
	workId: number;
	scope: ActivityScope;
}) {
	const request = {
		path: { workspaceSlug: scope.workspaceSlug, workId },
		query: { ...periodQuery(scope.period), team: scope.team, repo: scope.repo && [...scope.repo] },
	};
	const options = getActivityWorkEventsInfiniteOptions(request);
	const query = useInfiniteQuery({
		...options,
		initialPageParam: { path: request.path },
		getNextPageParam: (last) => last.nextCursor,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const paused = usePausedNextPage(options.queryKey, query.fetchStatus);
	const state = infiniteListState(
		query,
		(pages) => ({ rows: pages.flatMap(({ content }) => content) }),
		paused,
	);
	return <WorkEvents {...view} state={state} />;
}
