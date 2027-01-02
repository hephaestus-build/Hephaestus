import { useMutation, useMutationState, useQuery } from "@tanstack/react-query";

import {
	getDataExportStatusOptions,
	requestDataExportMutation,
} from "@/api/@tanstack/react-query.gen";
import { downloadDataExport } from "@/api/sdk.gen";
import { attachmentFilename, saveBlobFile } from "@/lib/download";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { isRecord } from "@/lib/is-record";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import type {
	DataExportState,
	ExportDataSettingProps,
} from "@/modules/accounts/privacy/ExportDataSetting";

const EXPORT_REQUEST_KEY = ["requestDataExport"];

// Export states that mean the server is still working — keep polling while in these.
const EXPORT_IN_PROGRESS = new Set(["PENDING", "PROCESSING"]);

// Give up polling after this long so a wedged export doesn't poll indefinitely.
const MAX_EXPORT_WAIT_MS = 3 * 60 * 1000;

/**
 * The data export (GDPR Art. 15 and 20). Requests an export, polls its status while the server prepares it,
 * then saves the download as a JSON Blob.
 */
export function useDataExport(): ExportDataSettingProps {
	const requestExport = useMutation({
		...filedUnder(EXPORT_REQUEST_KEY, requestDataExportMutation()),
		// The request outlives the settings: an export under way shows again when the person comes back.
		gcTime: Infinity,
		onError: () => {
			toast.error("We could not request your data export. Try again.");
		},
	});
	const latest = useMutationState({
		filters: { mutationKey: EXPORT_REQUEST_KEY },
		select: ({ state: { status, submittedAt, data } }) => ({
			status,
			submittedAt,
			id: isRecord(data) && typeof data.id === "number" ? data.id : undefined,
		}),
	}).at(-1);
	const exportId = latest?.id;
	const requestedAt = latest?.submittedAt ?? 0;

	const statusQuery = useQuery({
		...getDataExportStatusOptions({ path: { id: exportId ?? 0 } }),
		enabled: exportId !== undefined,
		refetchInterval: (query) => {
			const status = query.state.data?.status?.toUpperCase();
			const stillWorking = hasText(status) && EXPORT_IN_PROGRESS.has(status);
			if (!stillWorking) {
				return false;
			}
			return query.state.dataUpdatedAt - requestedAt < MAX_EXPORT_WAIT_MS ? 2000 : false;
		},
	});

	const status = statusQuery.data?.status?.toUpperCase();
	const inProgress = exportId !== undefined && hasText(status) && EXPORT_IN_PROGRESS.has(status);
	// Polling gave up while the export was still working — let the user retry rather than spin forever.
	const stalled = inProgress && statusQuery.dataUpdatedAt - requestedAt >= MAX_EXPORT_WAIT_MS;

	let state: DataExportState = "idle";
	if (latest?.status === "pending") {
		state = "requesting";
	} else if (stalled) {
		state = "stalled";
	} else if (inProgress) {
		state = "preparing";
	} else if (status === "READY") {
		state = "ready";
	} else if (status === "FAILED" || status === "EXPIRED") {
		state = "failed";
	}

	const download = useMutation({
		mutationFn: saveDataExport,
		onError: () => {
			toast.error("We could not download your export. Try again.");
		},
	});

	return {
		state,
		downloading: download.isPending,
		onRequest: () => requestExport.mutate({}),
		onDownload: () => {
			if (exportId !== undefined) {
				download.mutate(exportId);
			}
		},
	};
}

async function saveDataExport(exportId: number): Promise<void> {
	const { data, response } = await downloadDataExport({
		path: { id: exportId },
		parseAs: "blob",
		throwOnError: true,
	});
	// The server names the file. The fallback serves only a proxy that drops the header.
	saveBlobFile(
		data,
		attachmentFilename(response.headers.get("Content-Disposition")) ?? "hephaestus-export.json",
	);
}
