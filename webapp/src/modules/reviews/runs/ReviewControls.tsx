import { CatchBoundary } from "@tanstack/react-router";
import { Suspense, useRef, useState } from "react";
import { useLevelActionFocus } from "@/components/patterns/details/drawer/use-level-action-focus";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { STARTS_REVIEW } from "@/modules/platform/navigation/shared/open-confirmation";
import type { RepeatQuestionDialogProps } from "@/modules/reviews/requests/RepeatQuestionDialog";
import { hasEnded } from "./review-tally";
import type { LiveReviewData } from "./shared/live-review";

/** A review opens without the form for a question: its code loads when the reader reaches for the button. */
const questionForm = lazyComponent<RepeatQuestionDialogProps>(async () => {
	const form = await import("@/modules/reviews/requests/RepeatQuestionDialog");
	return form.RepeatQuestionDialog;
});

/** Loads the form for a question ahead of its first use, so the press then opens it in the same pass. */
export const loadQuestionForm = questionForm.preload;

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
	const { actionRef, finalFocus } = useLevelActionFocus();
	return (
		<>
			{cancel && (open || state === "stopping") && (
				<AlertDialog>
					<AlertDialogTrigger
						render={
							<Button
								ref={actionRef}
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
						finalFocus={finalFocus}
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
						data-agent-confirm={STARTS_REVIEW}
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

/** A load that fails here is tried again by the press, which shows the failure. */
function reachForQuestionForm() {
	void loadQuestionForm().catch(() => undefined);
}

function RepeatWithQuestion({ repeat }: { repeat: RepeatAction }) {
	const [open, setOpen] = useState(false);
	// The form stays mounted after its first use, so it also closes with its motion.
	const [used, setUsed] = useState(false);
	const [touch, setTouch] = useState(false);
	const button = useRef<HTMLButtonElement>(null);
	return (
		<>
			<Button
				ref={button}
				variant="ghost"
				size="sm"
				disabled={repeat.pending}
				focusableWhenDisabled
				aria-haspopup="dialog"
				onPointerEnter={reachForQuestionForm}
				onFocus={reachForQuestionForm}
				onClick={(_, { source }) => {
					setTouch(source === "touch");
					setUsed(true);
					setOpen(true);
				}}
			>
				Run again with a question
			</Button>
			{used && (
				<CatchBoundary getResetKey={() => "question-form"} errorComponent={QuestionFormUnavailable}>
					<Suspense fallback={null}>
						<QuestionForm
							open={open}
							onOpenChange={setOpen}
							onAsk={repeat.run}
							touch={touch}
							finalFocus={() => button.current}
						/>
					</Suspense>
				</CatchBoundary>
			)}
		</>
	);
}

function QuestionForm(props: RepeatQuestionDialogProps) {
	const Form = useLazyComponent(questionForm);
	return <Form {...props} />;
}

/** The code of the form did not load, for example because a deploy removed the file that this tab asks for. */
function QuestionFormUnavailable() {
	return (
		<p role="alert" className="basis-full text-sm text-destructive">
			We could not open the question form. Reload the page and try again.
		</p>
	);
}
