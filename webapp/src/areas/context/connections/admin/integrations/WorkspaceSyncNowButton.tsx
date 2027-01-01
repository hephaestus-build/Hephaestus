import { RefreshCwIcon } from "lucide-react";

import type { SyncJob } from "@/api/types.gen";
import { Button } from "@/components/ui/button";

import { JOB_TYPE_LABEL, jobTypeLabel, type SyncTriggerType, waitsToContinue } from "./sync-format";

export interface WorkspaceSyncNowButtonProps {
	onClick: () => void;
	/**
	 * The operation this button just started, or `null` when none is in flight.
	 *
	 * A type rather than a boolean because the surface has one trigger for two operations: a backfill
	 * launched from the split menu must announce itself as a backfill, and a flag could only say that
	 * *something* started.
	 */
	triggeringType?: SyncTriggerType | null;
	activeJob?: SyncJob | null;
	disabled?: boolean;
	/** The connection header can announce the run itself. */
	announce?: boolean;
	/**
	 * Requests the stopping job's own type again. Offered only where the caller can send that type; the
	 * server decides whether the old run is gone, so a still-running job comes back unchanged.
	 */
	onRecover?: () => void;
}

/**
 * The manual-sync trigger, and the only one on its card. With one visible trigger, a pending state can
 * only mean *this* trigger — Backfill is a menu item sharing the same mutation, not a second button.
 */
export function WorkspaceSyncNowButton({
	onClick,
	triggeringType = null,
	activeJob,
	disabled = false,
	announce = true,
	onRecover,
}: WorkspaceSyncNowButtonProps) {
	const stopping = activeJob?.cancelRequested === true;
	const canRecover =
		stopping && activeJob.type !== "INITIAL" && onRecover != null && triggeringType == null;
	const busy = !canRecover && (triggeringType != null || activeJob != null);
	let text = "Sync now";
	let announcement = "";
	if (activeJob != null && stopping) {
		const noun = activeJob.type === "BACKFILL" ? "backfill" : "sync";
		if (canRecover) {
			text = `Check and retry ${noun}`;
		} else if (triggeringType == null) {
			text = "Stopping…";
		} else {
			text = "Checking…";
		}
		announcement = `${jobTypeLabel(activeJob.type)} stopping`;
	} else if (activeJob?.status === "PENDING" && !waitsToContinue(activeJob)) {
		text = "Queued";
		announcement = `${jobTypeLabel(activeJob.type)} queued`;
	} else if (activeJob != null) {
		const waits = waitsToContinue(activeJob);
		text = waits ? "Waiting to continue…" : "Syncing…";
		announcement = `${jobTypeLabel(activeJob.type)} ${waits ? "waiting to continue" : "in progress"}`;
	} else if (triggeringType != null) {
		text = "Starting…";
		announcement = `Starting ${JOB_TYPE_LABEL[triggeringType].toLowerCase()}`;
	}

	return (
		<>
			<Button
				pending={busy}
				disabled={disabled}
				focusableWhenDisabled={disabled}
				variant="outline"
				size="sm"
				data-agent-confirm={
					canRecover
						? "Asks the server to run the sync that is stopping again."
						: "Starts a sync of this connection now."
				}
				onClick={canRecover ? onRecover : onClick}
			>
				<RefreshCwIcon className="size-4" />
				{text}
			</Button>
			{/* Announce sync start/progress to assistive tech; a plain button-label swap is not reliably
			announced. Empty when idle, so nothing is spoken before a run begins. Once the server has a job,
			the announcement names *that* job rather than the trigger's intent — a backfill request that
			landed behind a running reconciliation must not report the reconciliation as a backfill. */}
			{announce && (
				<span role="status" aria-live="polite" className="sr-only">
					{announcement}
				</span>
			)}
		</>
	);
}
