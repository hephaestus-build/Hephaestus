import { useState } from "react";
import { ItemReference } from "@/integrations/items/ItemReference";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";

import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

export interface RemoveChannelAlertDialogProps {
	/** Non-null drives the open state and names the channel being erased. */
	channel: SlackMonitoredChannel | null;
	onOpenChange: (open: boolean) => void;
	/** Confirm removal. Resolves on success (dialog closes), rejects to keep it open. */
	onConfirm: (input: { slackChannelId: string; reason?: string }) => Promise<void> | void;
	/**
	 * The id of the heading that takes focus once a removal takes the row and this dialog: the row's
	 * Remove button is gone, so focus has nothing to return to.
	 */
	removedFocusId: string;
}

/**
 * Destructive confirmation for a terminal erase. A channel that never got past PENDING has
 * nothing collected yet (no announcement was ever posted), so it gets a lighter variant:
 * accurate copy and no type-to-confirm gate. Every other state has real collected data, so the
 * admin types the stable Slack channel ID to confirm.
 */
export function RemoveChannelAlertDialog({
	channel,
	onOpenChange,
	onConfirm,
	removedFocusId,
}: RemoveChannelAlertDialogProps) {
	const [confirmText, setConfirmText] = useState("");
	const [reason, setReason] = useState("");
	const [mismatch, setMismatch] = useState(false);
	const [submitting, setSubmitting] = useState(false);
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);

	const reference = channel && (
		<ItemReference to={channel.reference} level="short" interactive={false} />
	);
	const channelId = channel?.slackChannelId ?? "";
	// Reading starts only after the announcement is confirmed and the channel becomes active.
	const nothingCollected =
		channel?.consentState === "PENDING" ||
		channel?.consentState === "ACTIVATING" ||
		channel?.consentState === "FAILED";
	const matches = nothingCollected || confirmText.trim() === channelId;

	// Reset the fields on close rather than remounting via a changing `key`, which would break the
	// AlertDialog's exit animation. The next open starts from a clean slate.
	function handleOpenChange(next: boolean) {
		if (!next) {
			setConfirmText("");
			setReason("");
			setMismatch(false);
			setSubmitting(false);
		}
		onOpenChange(next);
	}

	async function confirm() {
		if (!channel || submitting) {
			return;
		}
		// The confirm action stays enabled and validates here: a disabled button with no stated
		// reason leaves the admin guessing which of the two fields is wrong.
		if (!matches) {
			setMismatch(true);
			return;
		}

		setMismatch(false);
		setSubmitting(true);
		try {
			await onConfirm({
				slackChannelId: channel.slackChannelId,
				reason: reason.trim().length > 0 ? reason.trim() : undefined,
			});
			handleOpenChange(false);
		} catch {
			// Rejection = keep the dialog open. The mutation's onError already surfaced the
			// toast, so swallow here rather than let it escape as an unhandled rejection.
		}
		setSubmitting(false);
	}

	let actionLabel = "Remove and erase";
	if (submitting) {
		actionLabel = "Removing…";
	} else if (nothingCollected) {
		actionLabel = "Remove";
	}

	return (
		<AlertDialog
			open={channel != null}
			onOpenChange={(next, details) => {
				// A pending removal owns the dialog until its answer, so dismissing cannot clear it.
				if (!next && submitting) {
					details.cancel();
					return;
				}
				handleOpenChange(next);
			}}
		>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>
						Remove {reference}
						{nothingCollected ? "?" : " and erase its data?"}
					</AlertDialogTitle>
					<AlertDialogDescription>
						{nothingCollected ? (
							<>
								This stops the setup for this channel. Nothing has been collected from it yet,
								because no announcement was ever posted. You cannot undo this.
							</>
						) : (
							<>
								This permanently deletes <strong>all messages collected</strong> from this channel
								and every observation derived from them. Everyone in this workspace also loses the
								answers from Hephaestus that could have used these messages. With the default
								retention, those go back up to 400 days. You cannot undo this.
							</>
						)}
					</AlertDialogDescription>
				</AlertDialogHeader>

				<form
					className="space-y-4"
					onSubmit={(event) => {
						event.preventDefault();
						void confirm();
					}}
				>
					{!nothingCollected && (
						<Field invalid={mismatch}>
							<FieldLabel>
								Enter the channel ID <span className="font-mono font-medium">{channelId}</span> to
								confirm
							</FieldLabel>
							<Input
								value={confirmText}
								disabled={submitting}
								onChange={(e) => {
									setConfirmText(e.target.value);
									setMismatch(false);
								}}
								autoComplete="off"
								autoCapitalize="off"
								spellCheck={false}
							/>
							{mismatch && (
								<FieldError match>
									That does not match. Enter the channel ID exactly: {channelId}
								</FieldError>
							)}
						</Field>
					)}

					<Field>
						<FieldLabel>Reason (optional)</FieldLabel>
						<Textarea
							value={reason}
							disabled={submitting}
							onChange={(e) => setReason(e.target.value)}
						/>
						<FieldDescription>
							Saved in the consent history. Entries cannot be edited.
						</FieldDescription>
					</Field>

					<AlertDialogFooter>
						<AlertDialogCancel disabled={submitting}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							ref={keepFocusOnPage}
							type="submit"
							variant="destructive"
							pending={submitting}
						>
							{actionLabel}
						</AlertDialogAction>
					</AlertDialogFooter>
				</form>
			</AlertDialogContent>
		</AlertDialog>
	);
}
