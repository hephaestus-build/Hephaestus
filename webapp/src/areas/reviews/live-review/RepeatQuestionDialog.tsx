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

/** The longest question that the server takes. */
const QUESTION_LIMIT = 4000;

export interface RepeatQuestionDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Starts the new review. A question of only spaces counts as none. */
	onAsk: (question?: string) => void;
}

/** The question that a reader gives to a new review of the same work. */
export function RepeatQuestionDialog({ open, onOpenChange, onAsk }: RepeatQuestionDialogProps) {
	const [question, setQuestion] = useState("");
	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		onOpenChange(false);
		onAsk(question.trim() === "" ? undefined : question.trim());
		setQuestion("");
	};
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent>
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
								required
								maxLength={QUESTION_LIMIT}
								onChange={(event) => setQuestion(event.target.value)}
							/>
						</Field>
					</DialogBody>
					<DialogFooter>
						<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
						<Button type="submit" data-agent-confirm="Starts a new review of this work.">
							Run again
						</Button>
					</DialogFooter>
				</DialogForm>
			</DialogContent>
		</Dialog>
	);
}
