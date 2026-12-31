import { CheckIcon } from "lucide-react";
import { useState } from "react";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

/** The exact words that Hephaestus posts, read while the dialog is open. */
export type ReadersNoticeText = PanelState<{ paragraphs: readonly string[] }>;

/** A channel can get the notice while Hephaestus reads it and the notice is not there or on its way. */
export function needsReadersNotice({ consentState, readersNotice }: SlackMonitoredChannel) {
	return (
		consentState === "ACTIVE" && (readersNotice === "NOT_POSTED" || readersNotice === "FAILED")
	);
}

export interface ReadersNoticeDialogProps {
	/** The channels that the dialog opened for. Null closes it. */
	selection: readonly string[] | null;
	/** Each channel that can get the notice now. */
	channels: readonly SlackMonitoredChannel[];
	text: ReadersNoticeText;
	onOpenChange: (open: boolean) => void;
	/** Resolves when the server took the request, and rejects to keep the dialog open. */
	onPost: (slackChannelIds: readonly string[]) => Promise<void> | void;
}

/** Shows the notice word for word and the channels that get it, before anything is posted. */
export function ReadersNoticeDialog({
	selection,
	channels,
	text,
	onOpenChange,
	onPost,
}: ReadersNoticeDialogProps) {
	const [submitting, setSubmitting] = useState(false);
	return (
		<Dialog
			open={selection !== null}
			onOpenChange={(next, details) => {
				// A pending request owns the dialog until its answer.
				if (!next && submitting) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-lg" showCloseButton={!submitting}>
				<DialogHeader>
					<DialogTitle>Post thread access notice</DialogTitle>
					<DialogDescription>
						Only people who posted in a thread can currently read it in Hephaestus. Once Slack
						confirms the post, other members of this Hephaestus workspace can read it too. All
						readers must link their account from this Slack workspace and still have access to the
						channel.
					</DialogDescription>
				</DialogHeader>
				{selection !== null && (
					<NoticeForm
						// Each open starts from the channels it was opened for.
						key={selection.join(" ")}
						initial={selection}
						channels={channels}
						text={text}
						submitting={submitting}
						onSubmit={async (ids) => {
							setSubmitting(true);
							try {
								await onPost(ids);
								onOpenChange(false);
							} catch {
								// The dialog stays open. The route already said why in a toast.
							}
							setSubmitting(false);
						}}
					/>
				)}
			</DialogContent>
		</Dialog>
	);
}

function NoticeText({ text }: { text: ReadersNoticeText }) {
	if (text.status === "loading") {
		return <Skeleton className="h-20 w-full" />;
	}
	if (text.status === "error") {
		return <QueryErrorAlert title="Couldn’t load the notice" {...text} />;
	}
	return (
		<figure className="space-y-1.5">
			<figcaption className="text-sm font-medium">Notice preview</figcaption>
			<blockquote className="space-y-2 border-s-2 ps-3 text-sm text-muted-foreground">
				{text.paragraphs.map((paragraph) => (
					<p key={paragraph}>{paragraph}</p>
				))}
			</blockquote>
		</figure>
	);
}

function NoticeForm({
	initial,
	channels,
	text,
	submitting,
	onSubmit,
}: {
	initial: readonly string[];
	channels: readonly SlackMonitoredChannel[];
	text: ReadersNoticeText;
	submitting: boolean;
	onSubmit: (slackChannelIds: readonly string[]) => Promise<void>;
}) {
	const [chosen, setChosen] = useState(initial);
	// A channel that got the notice or left the list in the meantime is not sent.
	const selected = submitting
		? chosen
		: chosen.filter((id) => channels.some((channel) => channel.slackChannelId === id));
	const count = selected.length;
	return (
		<form
			className="min-w-0 space-y-4"
			onSubmit={(event) => {
				event.preventDefault();
				void onSubmit(selected);
			}}
		>
			<NoticeText text={text} />
			<div className="rounded-lg border">
				<Listbox
					aria-label="Select channels"
					value={selected}
					onValueChange={setChosen}
					disabled={submitting}
				>
					{channels.map((channel) => (
						<ListboxItem
							key={channel.slackChannelId}
							value={channel.slackChannelId}
							label={refText(channel.reference)}
						>
							<span
								aria-hidden="true"
								className="flex size-4 shrink-0 items-center justify-center rounded-xs border border-control-edge"
							>
								{selected.includes(channel.slackChannelId) && <CheckIcon className="size-3.5" />}
							</span>
							<span className="min-w-0 flex-1 truncate text-sm font-medium">
								<ItemReference to={channel.reference} level="short" interactive={false} />
							</span>
							{channel.readersNotice === "FAILED" && (
								<span className="text-xs text-destructive">Previous attempt failed</span>
							)}
						</ListboxItem>
					))}
				</Listbox>
			</div>
			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" disabled={submitting} />}>
					Cancel
				</DialogClose>
				<Button
					type="submit"
					pending={submitting}
					disabled={count === 0 || text.status !== "ready"}
				>
					{submitting ? "Posting…" : `Post in ${count} ${count === 1 ? "channel" : "channels"}`}
				</Button>
			</DialogFooter>
		</form>
	);
}
