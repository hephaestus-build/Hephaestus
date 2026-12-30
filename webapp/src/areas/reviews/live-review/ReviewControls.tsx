import { useState, type FormEvent } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import type { LiveReviewData, ReviewNote } from "./live-review";

/** One write of the page. Absent where the reader may not do it. */
export interface ReviewAction {
	pending: boolean;
	/** Why the last try did not work. */
	failed?: string;
	run: () => void;
}

export interface ReviewControlsProps {
	state: LiveReviewData["state"];
	cancel?: ReviewAction;
	repeat?: ReviewAction;
}

/** Cancel while the review is open, Run again after it ended. */
export function ReviewControls({ state, cancel, repeat }: ReviewControlsProps) {
	const open = state === "queued" || state === "running";
	const ended = state === "finished" || state === "stopped";
	return (
		<>
			{cancel && (open || state === "stopping") && (
				<AlertDialog>
					<AlertDialogTrigger
						render={
							<Button
								variant="outline"
								size="sm"
								pending={cancel.pending || state === "stopping"}
							>
								{cancel.pending || state === "stopping" ? "Canceling…" : "Cancel review"}
							</Button>
						}
					/>
					<ConfirmDialogContent
						title="Cancel review?"
						description="Its workflows stop after their current step. Results that they already recorded stay."
						confirmLabel="Cancel review"
						cancelLabel="Keep running"
						confirmVariant="destructive"
						onConfirm={cancel.run}
					/>
				</AlertDialog>
			)}
			{repeat && ended && (
				<Button variant="outline" size="sm" pending={repeat.pending} onClick={repeat.run}>
					{repeat.pending ? "Starting…" : "Run again"}
				</Button>
			)}
			{[cancel?.failed, repeat?.failed].map(
				(text) =>
					text !== undefined && (
						<p key={text} role="alert" className="basis-full text-sm text-destructive">
							{text}
						</p>
					),
			)}
		</>
	);
}

export interface ReviewNotesProps {
	notes: readonly ReviewNote[];
	/** Present while a workflow can still read a note, for a reader who may send one. */
	send?: { pending: boolean; failed?: string; run: (text: string) => void };
}

/** Notes to the workflows that run, and whether each was read. */
export function ReviewNotes({ notes, send }: ReviewNotesProps) {
	const [text, setText] = useState("");
	if (notes.length === 0 && !send) {
		return null;
	}
	const submit = (event: FormEvent) => {
		event.preventDefault();
		const value = text.trim();
		if (send && value !== "") {
			send.run(value);
			setText("");
		}
	};
	return (
		<div className="grid min-w-0 gap-3">
			{notes.length > 0 && (
				<ul className="grid min-w-0 gap-2 text-sm">
					{notes.map((note) => (
						<li key={note.id} className="grid min-w-0 gap-0.5 rounded-lg border px-3 py-2">
							<p className="whitespace-pre-wrap">{note.text}</p>
							<p className="text-xs text-muted-foreground">
								<RelativeTime value={note.sentAt} /> ·{" "}
								{note.readBy === undefined ? "Waiting" : `Read by ${note.readBy}`}
							</p>
						</li>
					))}
				</ul>
			)}
			{send && (
				<form onSubmit={submit} className="grid min-w-0 gap-2">
					<Field>
						<FieldLabel htmlFor="review-note">Note to the review</FieldLabel>
						<Textarea
							id="review-note"
							value={text}
							rows={2}
							onChange={(event) => setText(event.target.value)}
							aria-describedby="review-note-help"
						/>
						<FieldDescription id="review-note-help">
							Each workflow reads it before its next step. A note can name something to read. It
							cannot change a result.
						</FieldDescription>
					</Field>
					<div className="flex flex-wrap items-center gap-3">
						<Button type="submit" size="sm" pending={send.pending} disabled={text.trim() === ""}>
							{send.pending ? "Sending…" : "Send"}
						</Button>
						{send.failed !== undefined && (
							<p role="alert" className="text-sm text-destructive">
								{send.failed}
							</p>
						)}
					</div>
				</form>
			)}
		</div>
	);
}
