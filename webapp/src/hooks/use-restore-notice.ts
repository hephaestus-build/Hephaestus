import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

import {
	dismissRestoreNoticeMutation,
	getRestoreNoticeOptions,
	getRestoreNoticeQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { RestoreNotice as RestoreNoticeWire } from "@/api/types.gen";
import type { RestoreNoticeBannerState } from "@/components/layout/RestoreNoticeBanner";
import { isRecord } from "@/lib/is-record";
import { queryOperationId } from "@/lib/query-operation-id";
import { noteRestore } from "@/lib/restore-notice";

const FIVE_MINUTES_MS = 5 * 60_000;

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
 * The notice of the last restore, and the cache drop that goes with it. It reads on focus and every
 * five minutes. A tab that reads a restore that it did not see before drops every cached read, also
 * when the person dismissed the notice on another device: the data came from before the restore.
 * A failed read shows no banner: the notice is a note, and the next read tries again.
 */
export function useRestoreNotice(): RestoreNotice {
	const queryClient = useQueryClient();
	const notice = useQuery({
		...getRestoreNoticeOptions(),
		refetchInterval: FIVE_MINUTES_MS,
		refetchOnWindowFocus: true,
	});
	const dismiss = useMutation({
		...dismissRestoreNoticeMutation(),
		onSuccess: (saved) => queryClient.setQueryData(getRestoreNoticeQueryKey(), saved),
	});

	const data = noticeOf(notice.data);
	const restoredAtMs = data?.restoredAt.getTime();
	useEffect(() => {
		if (!notice.isSuccess) {
			return;
		}
		if (noteRestore(restoredAtMs === undefined ? undefined : new Date(restoredAtMs)).changed) {
			// Every read but this one: it holds the restore that was just seen. Reads on screen load again.
			void queryClient.resetQueries({
				predicate: (query) => queryOperationId(query.queryKey) !== "getRestoreNotice",
			});
		}
	}, [notice.isSuccess, restoredAtMs, queryClient]);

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
