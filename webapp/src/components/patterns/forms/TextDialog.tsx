import { InfoIcon } from "lucide-react";
import { useState } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
import { Field, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { problemStatusOf } from "@/lib/problem-detail";

/** One text and what the dialog says about it. */
export interface WrittenText {
	title: string;
	/** Who reads the text. */
	description: string;
	label: string;
	placeholder: string;
	/** The words that are saved now. Empty for a new text. */
	saved: string;
}

export interface TextDialogProps {
	/** The text that the person writes now. Without one, the dialog is closed. */
	text: WrittenText | undefined;
	pending?: boolean;
	/** Why the last save failed. After a conflict, `text` holds what is saved now. */
	error: unknown;
	onSave: (words: string) => void;
	onClose: () => void;
}

/**
 * **Use it** to write or change one text that another tab or Hephaestus can change too. The person's words stay in
 * the field after a conflict.
 */
export function TextDialog({ text, onClose, ...props }: TextDialogProps) {
	// The dialog keeps its content while it closes.
	const [shown, setShown] = useState(text);
	if (text !== undefined && text !== shown) {
		setShown(text);
	}
	return (
		<Dialog
			open={text !== undefined}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			<DialogContent>{shown !== undefined && <TextForm text={shown} {...props} />}</DialogContent>
		</Dialog>
	);
}

function TextForm({
	text: { title, description, label, placeholder, saved },
	pending = false,
	error,
	onSave,
}: Omit<TextDialogProps, "text" | "onClose"> & { text: WrittenText }) {
	const [words, setWords] = useState(saved);
	const trimmed = words.trim();
	const conflict = problemStatusOf(error) === 409;
	const canSave = trimmed !== "" && trimmed !== saved;

	return (
		<>
			<DialogHeader>
				<DialogTitle>{title}</DialogTitle>
				<DialogDescription>{description}</DialogDescription>
			</DialogHeader>
			<form
				className="grid gap-4"
				onSubmit={(event) => {
					event.preventDefault();
					if (canSave && !pending) {
						onSave(trimmed);
					}
				}}
			>
				{conflict && (
					<Alert variant="warning" urgent>
						<InfoIcon />
						<AlertTitle>This changed elsewhere</AlertTitle>
						<AlertDescription>
							{saved === ""
								? "It was removed meanwhile. Your words are not saved. Save again to add them."
								: `Your words are not saved. It now says: “${saved}” Save again to replace it.`}
						</AlertDescription>
					</Alert>
				)}
				{error !== null && !conflict && (
					<QueryErrorAlert error={error} title="We could not save this" />
				)}
				<Field>
					<FieldLabel>{label}</FieldLabel>
					<Textarea
						value={words}
						onChange={(event) => setWords(event.target.value)}
						placeholder={placeholder}
						rows={4}
						readOnly={pending}
					/>
				</Field>
				<DialogFooter>
					<DialogClose render={<Button variant="outline" />}>Cancel</DialogClose>
					<Button type="submit" disabled={!canSave} pending={pending}>
						{pending ? "Saving…" : "Save"}
					</Button>
				</DialogFooter>
			</form>
		</>
	);
}
