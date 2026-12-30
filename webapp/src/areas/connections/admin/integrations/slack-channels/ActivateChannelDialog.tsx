import { MegaphoneIcon } from "lucide-react";
import { useState } from "react";
import { ItemReference } from "@/integrations/items/ItemReference";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";

export interface ActivateChannelDialogProps {
	/** Non-null drives the open state and names the channel being activated. */
	channel: SlackMonitoredChannel | null;
	onOpenChange: (open: boolean) => void;
	/** Confirm activation. Resolves on success (dialog closes), rejects to keep it open. */
	onConfirm: (channel: SlackMonitoredChannel) => Promise<void> | void;
}

/**
 * Deliberate affirmative-consent step (a Dialog, not a Switch): activation posts a public
 * announcement and begins reading the channel, so the three consequences are enumerated
 * before the admin confirms. Also used for the retry flow when a FAILED channel needs a
 * second activation attempt.
 */
export function ActivateChannelDialog({
	channel,
	onOpenChange,
	onConfirm,
}: ActivateChannelDialogProps) {
	const [submitting, setSubmitting] = useState(false);
	const reference = channel && (
		<ItemReference to={channel.reference} level="short" interactive={false} />
	);
	const isRetry = channel?.consentState === "FAILED";
	const actionLabel = isRetry ? "Retry activation" : "Activate monitoring";

	async function confirm() {
		if (!channel) {
			return;
		}
		setSubmitting(true);
		try {
			await onConfirm(channel);
			onOpenChange(false);
		} catch {
			// Rejection = keep the dialog open. The mutation's onError already surfaced the
			// toast, so swallow here rather than let it escape as an unhandled rejection.
		}
		setSubmitting(false);
	}

	return (
		<Dialog
			open={channel != null}
			onOpenChange={(next, details) => {
				// A pending activation owns the dialog until its answer.
				if (!next && submitting) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent showCloseButton={!submitting}>
				<DialogHeader>
					<DialogTitle className="flex items-center gap-2">
						<MegaphoneIcon className="size-4" aria-hidden />
						<span>
							{actionLabel} for {reference}?
						</span>
					</DialogTitle>
					<DialogDescription>
						{isRetry ? "Retrying activation" : "Activating monitoring"} will:
					</DialogDescription>
				</DialogHeader>

				<ul className="list-disc space-y-1.5 pl-5 text-sm text-muted-foreground">
					<li>
						<strong>
							{isRetry ? "Confirm or post a visible announcement" : "Post a visible announcement"}
						</strong>{" "}
						in the channel so everyone knows Hephaestus is active.
					</li>
					<li>
						<strong>Read the channel’s messages</strong> after Slack confirms the announcement,
						including recent ones from before it.
					</li>
					<li>
						Let any member <strong>opt out</strong> individually from the app’s Home tab.
					</li>
				</ul>

				<DialogFooter>
					<DialogClose render={<Button variant="outline" disabled={submitting} />}>
						Cancel
					</DialogClose>
					<Button
						onClick={() => {
							void confirm();
						}}
						disabled={submitting}
					>
						{submitting ? "Requesting…" : actionLabel}
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
