import { useId, useState } from "react";

import { cn } from "cn";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

/** `FeedbackResponseRequestDTO.comment` caps the comment. */
const FEEDBACK_COMMENT_MAX_LENGTH = 2000;

export interface ResponseCommentBandProps {
	/** The form's accessible name: what the reader is answering. */
	name: string;
	label: string;
	placeholder: string;
	/** Any write is in flight, so every control waits. */
	pending?: boolean;
	/** The write in flight is this band's, so Send says "Sending…". */
	sending?: boolean;
	onSend?: (comment: string) => void;
	onSkip?: () => void;
	className?: string;
}

export function ResponseCommentBand({
	name,
	label,
	placeholder,
	pending = false,
	sending = false,
	onSend,
	onSkip,
	className,
}: ResponseCommentBandProps) {
	const fieldId = useId();
	const [comment, setComment] = useState("");

	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				onSend?.(comment);
			}}
			className={cn("flex flex-col gap-2.5 border-t bg-sidebar px-4 py-3", className)}
			aria-label={name}
		>
			<Label htmlFor={fieldId}>{label}</Label>
			<Input
				id={fieldId}
				value={comment}
				// Leading blanks are dropped as they are typed, so a line of spaces is an empty line.
				onChange={(event) => setComment(event.target.value.trimStart())}
				disabled={pending}
				maxLength={FEEDBACK_COMMENT_MAX_LENGTH}
				placeholder={placeholder}
				autoComplete="off"
			/>
			<div className="flex flex-wrap items-center justify-end gap-2">
				<Button type="button" variant="outline" disabled={pending} onClick={onSkip}>
					Skip
				</Button>
				<Button pending={sending} variant="highlight" type="submit" disabled={pending}>
					{sending ? "Sending…" : "Send"}
				</Button>
			</div>
		</form>
	);
}
