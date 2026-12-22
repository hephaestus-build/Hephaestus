import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { toast } from "@/lib/toast";

import {
	getDataExportStatusOptions,
	listPersonDataDeliveriesOptions,
	listWorkspacesOptions,
	requestDataExportMutation,
} from "@/api/@tanstack/react-query.gen";
import { deleteCurrentUser, downloadDataExport, downloadPersonDataDelivery } from "@/api/sdk.gen";
import type {
	DangerZoneSectionProps,
	DataExportState,
	DeliveredRecordsState,
} from "@/areas/accounts/settings/DangerZoneSection";
import { panelState } from "@/components/common/panel-state";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { attachmentFilename, saveBlobFile } from "@/lib/download";
import {
	isProblemType,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { recordAccountDeleted } from "@/runtime/auth/account-deleted-notice";
import { useAuth } from "@/runtime/auth/AuthContext";

// Export states that mean the server is still working — keep polling while in these.
const EXPORT_IN_PROGRESS = new Set(["PENDING", "PROCESSING"]);

// Give up polling after this long so a wedged export doesn't poll indefinitely.
const MAX_EXPORT_WAIT_MS = 3 * 60 * 1000;

/** The reader's data export and account deletion, for the Danger zone of their settings. */
export function useAccountDangerZone({
	onAccountDeleted,
}: {
	/** Called after the server accepts the deletion (e.g. open the sign-in page). */
	onAccountDeleted: () => void | Promise<void>;
}): DangerZoneSectionProps {
	return { dataExport: useDataExport(), deletion: useAccountDeletion(onAccountDeleted) };
}

/**
 * GDPR Art. 20 data export. Requests an export, polls its status while the server prepares it,
 * then saves the download as a JSON Blob.
 */
function useDataExport(): DangerZoneSectionProps["dataExport"] {
	const [exportId, setExportId] = useState<number | null>(null);
	const [requestedAt, setRequestedAt] = useState<number | null>(null);

	const requestExport = useMutation({
		...requestDataExportMutation(),
		onSuccess: (data) => {
			if (typeof data.id === "number") {
				setExportId(data.id);
				// oxlint-disable-next-line no-restricted-properties -- Read once on an event, and necessarily the same clock TanStack Query stamps `dataUpdatedAt` with: the stall check below subtracts one from the other.
				setRequestedAt(Date.now());
			} else {
				toast.error("We could not start your data export. Try again.");
			}
		},
		onError: () => {
			toast.error("We could not request your data export. Try again.");
		},
	});

	const statusQuery = useQuery({
		...getDataExportStatusOptions({ path: { id: exportId ?? 0 } }),
		enabled: exportId !== null,
		refetchInterval: (query) => {
			const status = query.state.data?.status?.toUpperCase();
			const stillWorking = hasText(status) && EXPORT_IN_PROGRESS.has(status);
			if (!stillWorking || requestedAt === null) {
				return stillWorking ? 2000 : false;
			}
			return query.state.dataUpdatedAt - requestedAt < MAX_EXPORT_WAIT_MS ? 2000 : false;
		},
	});

	const status = statusQuery.data?.status?.toUpperCase();
	const inProgress = exportId !== null && hasText(status) && EXPORT_IN_PROGRESS.has(status);
	// Polling gave up while the export was still working — let the user retry rather than spin forever.
	const stalled =
		inProgress &&
		requestedAt !== null &&
		statusQuery.dataUpdatedAt - requestedAt >= MAX_EXPORT_WAIT_MS;

	let state: DataExportState = "idle";
	if (requestExport.isPending) {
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

	// Records that an instance admin delivered for the reader's access request (ADR 0164): only theirs.
	const deliveries = useQuery(listPersonDataDeliveriesOptions());
	let delivered: DeliveredRecordsState = { status: "loading" };
	if (deliveries.isError) {
		delivered = {
			status: "error",
			onRetry: () => {
				void deliveries.refetch();
			},
		};
	} else if (deliveries.data) {
		delivered = {
			status: "ready",
			items: deliveries.data.map((entry) => ({ id: entry.id, expiresAt: entry.expiresAt })),
		};
	}
	const deliveredDownload = useMutation({
		mutationFn: saveDeliveredRecords,
		onError: (error) => {
			// A delivery that ended stays ended: trying again cannot help.
			toast.error(
				problemStatusOf(error) === 404
					? "These records are no longer available. Ask your privacy contact to deliver them again."
					: "We could not download these records. Try again.",
			);
			void deliveries.refetch();
		},
	});

	return {
		state,
		downloading: download.isPending,
		onRequest: () => requestExport.mutate({}),
		onDownload: () => {
			if (exportId !== null) {
				download.mutate(exportId);
			}
		},
		delivered,
		downloadingDelivered: deliveredDownload.isPending ? deliveredDownload.variables : undefined,
		onDownloadDelivered: (id) => deliveredDownload.mutate(id),
	};
}

async function saveDeliveredRecords(id: string): Promise<void> {
	const { data, response } = await downloadPersonDataDelivery({
		path: { id },
		parseAs: "blob",
		throwOnError: true,
	});
	// The SDK types this response as a string, although parseAs returns a Blob.
	const payload: unknown = data;
	if (!(payload instanceof Blob)) {
		throw new Error("The delivered records response is not a file.");
	}
	// The server names the file. The fallback serves only a proxy that drops the header.
	saveBlobFile(
		payload,
		attachmentFilename(response.headers.get("Content-Disposition")) ?? "hephaestus-records.json",
	);
}

async function saveDataExport(exportId: number): Promise<void> {
	const { data, response } = await downloadDataExport({
		path: { id: exportId },
		parseAs: "blob",
		throwOnError: true,
	});
	// The SDK types this response as a string, although parseAs returns a Blob.
	const payload: unknown = data;
	if (!(payload instanceof Blob)) {
		throw new Error("The data export response is not a file.");
	}
	// The server names the file. The fallback serves only a proxy that drops the header.
	saveBlobFile(
		payload,
		attachmentFilename(response.headers.get("Content-Disposition")) ?? "hephaestus-export.json",
	);
}

// The server requires the confirmation header to equal the caller's own account id
// (a deliberate "you know who you are" guard against forged/CSRF-style deletes).
// The sign-in page notice is recorded only when the server accepts the deletion.
async function deleteOwnAccount(accountId: string): Promise<void> {
	try {
		await deleteCurrentUser({ headers: { "X-Confirm-Delete": accountId }, throwOnError: true });
		recordAccountDeleted(accountId, "account-erasure-pending");
	} catch (error) {
		if (isProblemType(error, "account-erasure-accepted")) {
			recordAccountDeleted(
				accountId,
				problemStatusOf(error) === 409 ? "account-erasure-needs-admin" : "account-erasure-pending",
			);
		} else if (isProblemType(error, "journal-pending")) {
			recordAccountDeleted(accountId, "account-erasure-pending");
		} else {
			throw error;
		}
	}
}

/** GDPR Art. 17 account deletion of the signed-in account. */
function useAccountDeletion(
	onAccountDeleted: () => void | Promise<void>,
): DangerZoneSectionProps["deletion"] {
	const { getUserId } = useAuth();
	const accountId = getUserId();
	// Deleting an account cannot be undone, so the server asks for a recent sign-in instead of deleting.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const workspaces = useQuery(listWorkspacesOptions());
	const deleteAccount = useMutation({
		mutationFn: deleteOwnAccount,
		onSuccess: async () => {
			await onAccountDeleted();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not delete your account. Try again.");
		},
	});
	return {
		available: hasText(accountId),
		deleting: deleteAccount.isPending,
		solelyOwned: panelState(workspaces, (listed) => ({
			status: "ready" as const,
			items: listed
				.filter((workspace) => workspace.onlyOwner)
				.map((workspace) => ({
					slug: workspace.workspaceSlug,
					name: workspace.displayName,
					membersOpen: workspace.status === "ACTIVE",
				})),
		})),
		onDelete: () => {
			if (hasText(accountId)) {
				deleteAccount.mutate(accountId);
			}
		},
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open) => {
				if (!open) {
					setChallenge(undefined);
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			providers: confirmAccess.providers,
			loading: confirmAccess.loading,
			error: confirmAccess.error,
			onRetry: confirmAccess.retry,
			retrying: confirmAccess.retrying,
			onSignIn: confirmAccess.signIn,
		},
	};
}
