import { lazy, Suspense, useState } from "react";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { hasEnded, type LiveReviewData } from "./live-review";

/** A review opens without the form for a question: the reader loads it with the press that opens it. */
const RepeatQuestionDialog = lazy(async () => {
	const { RepeatQuestionDialog: Dialog } = await import("./RepeatQuestionDialog");
	return { default: Dialog };
});

/** One write of the page. Absent where the reader may not do it. */
export interface ReviewAction {
	pending: boolean;
	/** Why the last try did not work. */
	failed?: string;
	run: () => void;
}

/** A new review of the same work. It continues this one. The reader may give it a question. */
export interface RepeatAction extends Omit<ReviewAction, "run"> {
	run: (question?: string) => void;
}

export interface ReviewControlsProps {
	state: LiveReviewData["state"];
	cancel?: ReviewAction;
	repeat?: RepeatAction;
}

/** Cancel while the review is open, Run again after it ended. */
export function ReviewControls({ state, cancel, repeat }: ReviewControlsProps) {
	const open = state === "queued" || state === "running";
	return (
		<>
			{cancel && (open || state === "stopping") && (
				<AlertDialog>
					<AlertDialogTrigger
						render={
							<Button variant="outline" size="sm" pending={cancel.pending || state === "stopping"}>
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
			{repeat && hasEnded(state) && (
				<>
					<Button
						variant="outline"
						size="sm"
						pending={repeat.pending}
						data-agent-confirm="Starts a new review of this work."
						onClick={() => repeat.run()}
					>
						{repeat.pending ? "Starting…" : "Run again"}
					</Button>
					<RepeatWithQuestion repeat={repeat} />
				</>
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

function RepeatWithQuestion({ repeat }: { repeat: RepeatAction }) {
	const [open, setOpen] = useState(false);
	// The form stays mounted after its first use, so it also closes with its motion.
	const [used, setUsed] = useState(false);
	return (
		<>
			<Button
				variant="ghost"
				size="sm"
				disabled={repeat.pending}
				aria-haspopup="dialog"
				onClick={() => {
					setUsed(true);
					setOpen(true);
				}}
			>
				Run again with a question
			</Button>
			{used && (
				<Suspense fallback={null}>
					<RepeatQuestionDialog open={open} onOpenChange={setOpen} onAsk={repeat.run} />
				</Suspense>
			)}
		</>
	);
}
