import {
	type QueryKey,
	useInfiniteQuery,
	useMutation,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useEffectEvent, useState } from "react";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";

import {
	listFailedEventsInfiniteOptions,
	listInstanceFailedEventsInfiniteOptions,
	replayFailedEventMutation,
	replayInstanceFailedEventMutation,
} from "@/api/@tanstack/react-query.gen";
import type { FailedEvent, CursorPageDtoFailedEvent, IntegrationKind } from "@/api/types.gen";
import type { FailedEventsProps } from "@/areas/connections/admin/integrations/FailedEvents";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import {
	problemDetailOf,
	problemIsRetryable,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import {
	infiniteListState,
	type InfiniteQueryLike,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const PAGE_SIZE = 50;
const REPLAY_MUTATION_KEY = ["replayFailedEvent"];
/** The list, and the read that decides whether the integrations overview warns. */
const READS_OF_FAILED_EVENTS: ReadonlySet<string> = new Set(["listFailedEvents"]);

/** Nothing tells the client that a replayed event failed again, so the list is read again after a replay. */
const AFTER_REPLAY_POLL_MS = 15_000;

export function useWorkspaceFailedEvents(
	workspaceSlug: string,
	provider?: IntegrationKind,
): FailedEventsProps {
	const queryClient = useQueryClient();
	const workspace = { workspaceSlug };
	const options = listFailedEventsInfiniteOptions({
		path: workspace,
		query: { size: PAGE_SIZE, provider },
	});
	const replays = useReplays(syncPollInterval(false));
	const query = useInfiniteQuery({
		...options,
		initialPageParam: { path: workspace, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		refetchInterval: ({ state }) => replays.pollIntervalAfter(state.error),
	});
	const replay = useMutation({
		...filedUnder(REPLAY_MUTATION_KEY, replayFailedEventMutation()),
		onSuccess: replays.onSuccess,
		onError: (error, { path }) => replays.onError(error, path.id),
		onSettled: async () =>
			invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_FAILED_EVENTS),
	});
	return {
		...useFailedEvents(query, options.queryKey, replays.replayed),
		onReplay: ({ id }) => replay.mutate({ path: { ...workspace, id } }),
	};
}

/** The installation events that no workspace owns. A replay can ask for a fresh sign-in first. */
export function useInstallationFailedEvents() {
	const queryClient = useQueryClient();
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const options = listInstanceFailedEventsInfiniteOptions({ query: { size: PAGE_SIZE } });
	const replays = useReplays(false);
	const query = useInfiniteQuery({
		...options,
		initialPageParam: { query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
		refetchInterval: ({ state }) => replays.pollIntervalAfter(state.error),
	});
	const replay = useMutation({
		...filedUnder(REPLAY_MUTATION_KEY, replayInstanceFailedEventMutation()),
		onSuccess: replays.onSuccess,
		onError: (error, { path }) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp === undefined) {
				replays.onError(error, path.id);
			} else {
				setChallenge(stepUp);
			}
		},
		onSettled: async () => queryClient.invalidateQueries({ queryKey: options.queryKey }),
	});
	const failedEvents: FailedEventsProps = {
		...useFailedEvents(query, options.queryKey, replays.replayed),
		onReplay: ({ id }) => replay.mutate({ path: { id } }),
	};
	return { failedEvents, challenge, closeChallenge: () => setChallenge(undefined) };
}

/** @param idlePoll how often the list is read again when nobody replayed an event here. */
function useReplays(idlePoll: number | false) {
	const [replayed, setReplayed] = useState<readonly FailedEvent[]>([]);
	return {
		replayed,
		pollIntervalAfter: (error: unknown) => {
			if (error !== null && !problemIsRetryable(error)) {
				return false;
			}
			return replayed.length > 0 ? AFTER_REPLAY_POLL_MS : idlePoll;
		},
		onSuccess: (event: FailedEvent) => {
			setReplayed((current) => [...current.filter(({ id }) => id !== event.id), event]);
			toast.success(`Event ${event.id} waits to be handled again`, {
				description: "If it fails again, this page says so.",
			});
		},
		onError: (error: unknown, id: number) => {
			toast.error(`We could not replay event ${id}`, {
				// The server gives the same answer to a reader who lost access to the workspace.
				description:
					problemStatusOf(error) === 404
						? "It is no longer a failed event, or you no longer have access to it."
						: problemDetailOf(error),
			});
		},
	};
}

function useFailedEvents(
	query: InfiniteQueryLike<CursorPageDtoFailedEvent>,
	queryKey: QueryKey,
	replayed: readonly FailedEvent[],
) {
	useQueryReadRefusal(queryKey, query.isError, query.error);
	useReadToReplayed(query, replayed);
	return {
		state: infiniteListState(
			query,
			(pages) => ({
				events: withReplayed(
					pages.flatMap((page) => page.content),
					replayed,
				),
			}),
			usePausedNextPage(queryKey, query.fetchStatus),
		),
		replaying: usePendingMutationIds(REPLAY_MUTATION_KEY, (variables) =>
			pathNumber(variables, "id"),
		),
	};
}

/**
 * A list that a replay made shorter can fit fewer pages, and a poll reads only the pages it has. So the
 * event could fail again on a page that nothing reads.
 */
function useReadToReplayed(
	query: InfiniteQueryLike<CursorPageDtoFailedEvent>,
	replayed: readonly FailedEvent[],
) {
	const lastRead = loadedPages(query.data).at(-1)?.content.at(-1)?.id ?? 0;
	const isBehind =
		query.hasNextPage &&
		!query.isFetching &&
		!query.isError &&
		replayed.some(({ id }) => id > lastRead);
	const readNextPage = useEffectEvent(() => {
		void query.fetchNextPage({ cancelRefetch: false });
	});
	useEffect(() => {
		if (isBehind) {
			readNextPage();
		}
	}, [isBehind]);
}

/**
 * The server lists a replayed event only when it fails again, so an event replayed here keeps its row
 * until then. A listed row that failed before the replay is a read that the replay overtook.
 */
function withReplayed(listed: FailedEvent[], replayed: readonly FailedEvent[]) {
	const events = new Map(listed.map((event) => [event.id, event]));
	for (const event of replayed) {
		const again = events.get(event.id);
		if (
			again === undefined ||
			(event.replayedAt !== undefined && again.failedAt < event.replayedAt)
		) {
			events.set(event.id, event);
		}
	}
	return [...events.values()].sort((left, right) => left.id - right.id);
}
