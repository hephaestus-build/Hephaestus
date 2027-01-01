import { MegaphoneIcon } from "lucide-react";
import { useState } from "react";

import type { ConnectionChannel } from "@/api/types.gen";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
	channel: ConnectionChannel | null;
	reviewModel: "ready" | "missing" | "loading" | "unknown";
	onOpenChange: (open: boolean) => void;
	/** Confirm activation. Resolves on success (dialog closes), rejects to keep it open. */
	onConfirm: (channel: ConnectionChannel) => Promise<void> | void;
}

/**
 * Deliberate affirmative-consent step (a Dialog, not a Switch): activation posts a public
 * announcement and begins reading the channel, so the consequences are enumerated
 * before the admin confirms. Also used for the retry flow when a FAILED channel needs a
 * second activation attempt.
 */
export function ActivateChannelDialog({
	channel,
	reviewModel,
	onOpenChange,
	onConfirm,
}: ActivateChannelDialogProps) {
	const [submitting, setSubmitting] = useState(false);
	const isRetry = channel?.consent === "failed";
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
							{actionLabel} for #{channel?.name}?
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
						<strong>Keep practice feedback private.</strong> Each author can read it on their
						Practices page.
					</li>
					<li>
						Let any member <strong>opt out</strong> individually from the app’s Home tab.
					</li>
				</ul>

				{reviewModel === "loading" && <p role="status">Checking the review model…</p>}
				{reviewModel === "unknown" && (
					<Alert variant="warning">
						<AlertTitle>We couldn’t check the review model</AlertTitle>
						<AlertDescription>
							Check Practice reviews in AI models. Hephaestus needs a review model to answer
							questions in this channel.
						</AlertDescription>
					</Alert>
				)}
				{reviewModel === "missing" && (
					<Alert variant="warning">
						<AlertTitle>Hephaestus can’t answer in this channel yet</AlertTitle>
						<AlertDescription>
							In AI models, choose a model for Practice reviews. Hephaestus uses it to answer
							questions in shared threads.
						</AlertDescription>
					</Alert>
				)}
				<DialogFooter>
					<DialogClose render={<Button variant="outline" disabled={submitting} />}>
						Cancel
					</DialogClose>
					<Button
						onClick={() => {
							void confirm();
						}}
						disabled={submitting || reviewModel === "loading"}
					>
						{submitting ? "Requesting…" : actionLabel}
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
