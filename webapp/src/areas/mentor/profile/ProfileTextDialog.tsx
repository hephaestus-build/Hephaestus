import { InfoIcon } from "lucide-react";
import { useState } from "react";

import type { FeedbackPreference, LearningGoal, OwnNote } from "@/api/types.gen";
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

/** One text of the profile. Without `saved`, the person writes a new one. */
export type ProfileText =
	| { kind: "goal"; saved?: LearningGoal }
	| { kind: "preference"; saved?: FeedbackPreference }
	| { kind: "note"; saved?: OwnNote };

/** A text of the profile that the server holds. */
export type SavedText = {
	[K in ProfileText["kind"]]: Required<Extract<ProfileText, { kind: K }>>;
}[ProfileText["kind"]];

const COPY = {
	goal: {
		add: "Add a learning goal",
		edit: "Edit your learning goal",
		label: "What do you want to get better at?",
		placeholder: "For example: write review comments that say why.",
	},
	preference: {
		add: "Say how you want feedback",
		edit: "Edit how you want feedback",
		label: "How do you want feedback?",
		placeholder: "For example: ask me a question before you give me the answer.",
	},
	note: {
		add: "Write about yourself",
		edit: "Edit what you wrote about yourself",
		label: "What should Hephaestus know about you?",
		placeholder: "For example: I am new to this language, but I know databases well.",
	},
} satisfies Record<ProfileText["kind"], object>;

export function wordsOf(text: ProfileText) {
	return (text.kind === "note" ? text.saved?.text : text.saved?.words) ?? "";
}

export interface ProfileTextDialogProps {
	/** The text that the person writes now. Without one, the dialog is closed. */
	text: ProfileText | undefined;
	pending?: boolean;
	/** Why the last save failed. After a conflict, `text` holds what is saved now. */
	error: unknown;
	onSave: (text: ProfileText, words: string) => void;
	onClose: () => void;
}

export function ProfileTextDialog({ text, onClose, ...props }: ProfileTextDialogProps) {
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
	text,
	pending = false,
	error,
	onSave,
}: Omit<ProfileTextDialogProps, "text" | "onClose"> & { text: ProfileText }) {
	const saved = wordsOf(text);
	const [words, setWords] = useState(saved);
	const { add, edit, label, placeholder } = COPY[text.kind];
	const trimmed = words.trim();
	const conflict = problemStatusOf(error) === 409;
	const canSave = trimmed !== "" && trimmed !== saved;

	return (
		<>
			<DialogHeader>
				<DialogTitle>{text.saved === undefined ? add : edit}</DialogTitle>
				<DialogDescription>
					Hephaestus reads this when it talks with you, in each of your workspaces.
				</DialogDescription>
			</DialogHeader>
			<form
				className="grid gap-4"
				onSubmit={(event) => {
					event.preventDefault();
					if (canSave && !pending) {
						onSave(text, trimmed);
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
