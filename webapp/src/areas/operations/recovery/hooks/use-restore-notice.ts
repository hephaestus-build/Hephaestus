import { type QueryClient, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

import {
	dismissRestoreNoticeMutation,
	getRestoreNoticeOptions,
	getRestoreNoticeQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { RestoreNotice as RestoreNoticeWire } from "@/api/types.gen";
import { noteRestore } from "@/areas/operations/recovery/lib/restore-notice";
import type { RestoreNoticeBannerState } from "@/areas/operations/recovery/notice/RestoreNoticeBanner";
import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";

const FIVE_MINUTES_MS = 5 * 60_000;

/** Every read but the notice's own: it holds the restore that was just seen. */
function isNotTheNotice(query: { queryKey: readonly unknown[] }): boolean {
	return queryOperationId(query.queryKey) !== "getRestoreNotice";
}

/**
 * Drops what a tab read before a restore. A request still in flight can carry a result from before the
 * restore, so every one is cancelled first. A read on screen then loads again and keeps its data until
 * then, so the person stays signed in and an open form keeps its input. Every other read is dropped.
 */
async function dropReadsFromBeforeTheRestore(queryClient: QueryClient): Promise<void> {
	await queryClient.cancelQueries({ predicate: isNotTheNotice });
	await Promise.all([
		queryClient.resetQueries({ predicate: isNotTheNotice, type: "inactive" }),
		queryClient.invalidateQueries({ predicate: isNotTheNotice, type: "active" }),
	]);
}

/** The client reads a 204 as an empty object: the instance was never restored, or the account is newer. */
function noticeOf(data: unknown): RestoreNoticeWire | undefined {
	if (
		isRecord(data) &&
		data.restoredAt instanceof Date &&
		data.restorePoint instanceof Date &&
		typeof data.dismissed === "boolean"
	) {
		return {
			restoredAt: data.restoredAt,
			restorePoint: data.restorePoint,
			dismissed: data.dismissed,
		};
	}
	return undefined;
}

export interface RestoreNotice {
	banner: RestoreNoticeBannerState;
	onDismiss: () => void;
}

/**
 * The notice of the last restore, and the cache drop that goes with it. It reads whenever the tab
 * becomes visible again, and every five minutes while it stays visible. A tab that reads a restore
 * that it did not see before drops every cached read, also when the person dismissed the notice on
 * another device: the data came from before the restore.
 * {@link onNewRestore} then reloads what the router's loaders hold, which no query covers.
 * A failed read shows no banner: the notice is a note, and the next read tries again.
 */
export function useRestoreNotice(onNewRestore?: () => void): RestoreNotice {
	const queryClient = useQueryClient();
	const notice = useQuery({
		...getRestoreNoticeOptions(),
		refetchInterval: FIVE_MINUTES_MS,
		refetchOnWindowFocus: true,
		// Every time the tab becomes visible again it checks: a stale time would skip a recent read.
		staleTime: 0,
	});
	const dismiss = useMutation({
		...dismissRestoreNoticeMutation(),
		onSuccess: async (saved) => {
			// A read that started before the dismissal can answer after it, with the notice not yet dismissed.
			await queryClient.cancelQueries({ queryKey: getRestoreNoticeQueryKey() });
			queryClient.setQueryData(getRestoreNoticeQueryKey(), saved);
		},
	});

	const data = noticeOf(notice.data);
	const restoredAtMs = data?.restoredAt.getTime();
	useEffect(() => {
		if (!notice.isSuccess) {
			return;
		}
		if (noteRestore(restoredAtMs === undefined ? undefined : new Date(restoredAtMs)).changed) {
			void dropReadsFromBeforeTheRestore(queryClient);
			onNewRestore?.();
		}
	}, [notice.isSuccess, restoredAtMs, queryClient, onNewRestore]);

	let banner: RestoreNoticeBannerState = { status: "loading" };
	if (notice.isSuccess) {
		banner =
			data === undefined || data.dismissed
				? { status: "empty" }
				: { status: "shown", restorePoint: data.restorePoint, pending: dismiss.isPending };
		if (dismiss.isError && data !== undefined && !data.dismissed) {
			banner = { status: "error", restorePoint: data.restorePoint };
		}
	}
	return {
		banner,
		onDismiss: () => {
			if (data !== undefined) {
				dismiss.mutate({ body: { restoredAt: data.restoredAt } });
			}
		},
	};
}
