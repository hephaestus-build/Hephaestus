import { type SubmitEvent, useState } from "react";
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
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { STARTS_REVIEW } from "@/modules/platform/navigation/shared/open-confirmation";

/** The longest question that the server takes. */
const QUESTION_LIMIT = 4000;

export interface RepeatQuestionDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Starts the new review. A question of only spaces counts as none. */
	onAsk: (question?: string) => void;
	/** The reader opened the form by touch: focus stays off the field, so no on-screen keyboard appears. */
	touch: boolean;
	/** The button that opened the form. No trigger part names it, because the form loads after the press. */
	finalFocus: () => HTMLElement | null;
}

/** The question that a reader gives to a new review of the same work. */
export function RepeatQuestionDialog({
	open,
	onOpenChange,
	onAsk,
	touch,
	finalFocus,
}: RepeatQuestionDialogProps) {
	// The question stays after the submit: a request that fails gives the reader the text back.
	const [question, setQuestion] = useState("");
	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		onOpenChange(false);
		onAsk(question.trim() === "" ? undefined : question.trim());
	};
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent initialFocus={touch ? "content" : "auto"} finalFocus={finalFocus}>
				<DialogForm onSubmit={submit}>
					<DialogHeader>
						<DialogTitle>Run again with a question</DialogTitle>
						<DialogDescription>
							The new review continues this one and answers your question.
						</DialogDescription>
					</DialogHeader>
					<DialogBody className="py-1">
						<Field>
							<FieldLabel>Question for the new review</FieldLabel>
							<Textarea
								value={question}
								rows={3}
								maxLength={QUESTION_LIMIT}
								onChange={(event) => setQuestion(event.target.value)}
							/>
						</Field>
					</DialogBody>
					<DialogFooter>
						<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
						<Button type="submit" data-agent-confirm={STARTS_REVIEW}>
							Run again
						</Button>
					</DialogFooter>
				</DialogForm>
			</DialogContent>
		</Dialog>
	);
}
