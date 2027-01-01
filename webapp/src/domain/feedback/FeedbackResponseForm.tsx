import { useState } from "react";

import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";

/** The limit on FeedbackResponseRequest.comment. */
const FEEDBACK_COMMENT_MAX_LENGTH = 2000;

export const ADMINS_CAN_READ = "Your workspace admins can read this.";

export interface FeedbackResponseFormProps {
	name: string;
	label: string;
	placeholder: string;
	submitLabel: string;
	/** Whether the workspace admins can read what the person writes here. An older answer stays closed to them. */
	adminsCanRead: boolean;
	/** A rating can still be saving when its note opens. */
	disabled?: boolean;
	pending?: boolean;
	/** Offer permanent removal only when the disagreement affects a comment on the work. */
	removal?: { label: string; description: string; confirmLabel: string };
	onSave?: (comment: string, removeComment: boolean) => void;
	onCancel?: () => void;
}

/**
 * The form in which a person answers feedback in their own words: a note, or the reason for a disagreement.
 *
 * **Use it** under feedback, after the person chose a response that takes text.
 * **Not for** a message to Hephaestus: that is the conversation. Not for an admin's mark on a Check: that has its own dialog.
 *
 * It says who can read the text before the person writes: "Your workspace admins can read this." Cancel
 * discards the draft and keeps the earlier response. `removal` offers to remove the comment on the work,
 * and only where the disagreement affects one. `pending` keeps the focus of the button.
 */
export function FeedbackResponseForm({
	name,
	label,
	placeholder,
	submitLabel,
	adminsCanRead,
	pending = false,
	disabled = false,
	removal,
	onSave,
	onCancel,
}: FeedbackResponseFormProps) {
	const [comment, setComment] = useState("");
	const [removeComment, setRemoveComment] = useState(false);
	const locked = disabled || pending;
	const removing = removal !== undefined && removeComment;
	const action = removing ? removal.confirmLabel : submitLabel;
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
				<Input
					value={comment}
					onChange={(event) => setComment(event.target.value.trimStart())}
					disabled={locked}
					maxLength={FEEDBACK_COMMENT_MAX_LENGTH}
					placeholder={placeholder}
					autoComplete="off"
				/>
				{adminsCanRead && <FieldDescription>{ADMINS_CAN_READ}</FieldDescription>}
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
