import { useState } from "react";

import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";

import { REMOVE_COMMENTS_CONFIRMATION } from "./comment-removal";

/** The server accepts up to this many characters in a feedback note. */
const FEEDBACK_COMMENT_MAX_LENGTH = 2000;

export interface FeedbackResponseFormProps {
	name: string;
	label: string;
	placeholder: string;
	submitLabel: string;
	initialComment?: string;
	/** A rating can still be saving when its note opens. */
	disabled?: boolean;
	pending?: boolean;
	/** Offer permanent removal only when the disagreement affects a comment on the work. */
	removal?: { label: string; description: string };
	onSave?: (comment: string, removeComment: boolean) => void;
	onCancel?: () => void;
}

/** Save a note or a response. Cancel discards the draft and keeps the previous response. */
export function FeedbackResponseForm({
	name,
	label,
	placeholder,
	submitLabel,
	initialComment = "",
	pending = false,
	disabled = false,
	removal,
	onSave,
	onCancel,
}: FeedbackResponseFormProps) {
	const [comment, setComment] = useState(initialComment);
	const [removeComment, setRemoveComment] = useState(false);
	const locked = disabled || pending;
	const removing = removal !== undefined && removeComment;
	const action = removing ? REMOVE_COMMENTS_CONFIRMATION.confirmLabel : submitLabel;
	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				if (!locked) {
					onSave?.(comment, removing);
				}
			}}
			className="flex flex-col gap-3 rounded-lg bg-sidebar px-4 py-3"
			aria-label={name}
		>
			<Field>
				<FieldLabel>{label}</FieldLabel>
				<Textarea
					rows={2}
					value={comment}
					onValueChange={(value) => setComment(value.trimStart())}
					disabled={locked}
					maxLength={FEEDBACK_COMMENT_MAX_LENGTH}
					placeholder={placeholder}
					autoComplete="off"
				/>
				<FieldDescription>Your workspace admins can read this.</FieldDescription>
			</Field>
			{removal !== undefined && (
				<Field orientation="horizontal">
					<Checkbox checked={removeComment} onCheckedChange={setRemoveComment} disabled={locked} />
					<FieldContent>
						<FieldLabel>{removal.label}</FieldLabel>
						<FieldDescription>{removal.description}</FieldDescription>
					</FieldContent>
				</Field>
			)}
			<div className="flex flex-wrap items-center justify-end gap-2">
				<Button type="button" variant="ghost" disabled={locked} onClick={onCancel}>
					Cancel
				</Button>
				<Button
					pending={pending}
					type="submit"
					disabled={disabled}
					variant={removing ? "destructive" : "default"}
				>
					{pending ? "Saving…" : action}
				</Button>
			</div>
		</form>
	);
}
