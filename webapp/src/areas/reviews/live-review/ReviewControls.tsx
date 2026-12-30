import { type SubmitEvent, useState } from "react";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { hasEnded, type LiveReviewData } from "./live-review";

/** One write of the page. Absent where the reader may not do it. */
export interface ReviewAction {
	pending: boolean;
	/** Why the last try did not work. */
	failed?: string;
	run: () => void;
}

/** A new review of the same work. It continues this one. */
export interface RepeatAction extends Omit<ReviewAction, "run"> {
	/** The server takes a question for the new review. The page then asks for one first. */
	question?: boolean;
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
			{repeat && hasEnded(state) && repeat.question !== true && (
				<Button variant="outline" size="sm" pending={repeat.pending} onClick={() => repeat.run()}>
					{repeat.pending ? "Starting…" : "Run again"}
				</Button>
			)}
			{repeat && hasEnded(state) && repeat.question === true && (
				<RepeatWithQuestion repeat={repeat} />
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
	const [question, setQuestion] = useState("");
	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		setOpen(false);
		repeat.run(question.trim() === "" ? undefined : question.trim());
		setQuestion("");
	};
	return (
		<Dialog open={open} onOpenChange={setOpen}>
			<DialogTrigger
				render={
					<Button variant="outline" size="sm" pending={repeat.pending}>
						{repeat.pending ? "Starting…" : "Run again"}
					</Button>
				}
			/>
			<DialogContent>
				<DialogForm onSubmit={submit}>
					<DialogHeader>
						<DialogTitle>Run again</DialogTitle>
						<DialogDescription>The new review continues this one.</DialogDescription>
					</DialogHeader>
					<DialogBody className="py-1">
						<Field>
							<FieldLabel>Question for the new review (optional)</FieldLabel>
							<Textarea
								value={question}
								rows={3}
								onChange={(event) => setQuestion(event.target.value)}
							/>
						</Field>
					</DialogBody>
					<DialogFooter>
						<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
						<Button type="submit">Run again</Button>
					</DialogFooter>
				</DialogForm>
			</DialogContent>
		</Dialog>
	);
}
