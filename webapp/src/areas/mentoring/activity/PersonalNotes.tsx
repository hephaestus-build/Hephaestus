import { NotebookPenIcon, PlusIcon } from "lucide-react";
import { useId, useState } from "react";

import type { PersonalNote } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Item, ItemActions, ItemContent, ItemDescription, ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

/** The server's limit for the text of a note. */
const NOTE_MAX_LENGTH = 16_384;

/** The change of one note that is in flight or that failed. A new note has no id yet. */
export interface NoteChange {
	id: string | undefined;
	action: "save" | "delete";
	pending: boolean;
	error?: unknown;
}

export interface PersonalNotesProps {
	state: PanelState<{ notes: PersonalNote[] }>;
	change?: NoteChange;
	/** Saves a new note, or new text for `note`. Resolves to whether the server took it. */
	onSave: (text: string, note?: PersonalNote) => Promise<boolean>;
	onDelete: (note: PersonalNote) => void;
}

/** The notes that Hephaestus and the reader keep for later answers, each with its own Edit and Delete. */
export function PersonalNotes({ state, change, onSave, onDelete }: PersonalNotesProps) {
	const id = useId();
	const [adding, setAdding] = useState(false);
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your notes"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading notes…">
				<ItemGroup variant="outline" render={<ul />} className="max-w-3xl">
					{[0, 1].map((row) => (
						<Item key={row} render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-full max-w-md" />
								<Skeleton className="h-3 w-32" />
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	}
	const busy = change?.pending === true;
	const add = (
		<Button size="sm" disabled={busy} onClick={() => setAdding(true)}>
			<PlusIcon data-icon="inline-start" />
			Add note
		</Button>
	);
	return (
		<div
			id={id}
			tabIndex={-1}
			className="flex max-w-3xl flex-col gap-4 focus-visible:outline-hidden"
		>
			<div className="flex flex-wrap items-start justify-between gap-3">
				<p className="max-w-prose text-sm text-muted-foreground">
					Hephaestus keeps notes so that it remembers what matters for later answers. You and
					Hephaestus read them, and no admin can open them in the app. You can add a note, and
					change or delete each one.
				</p>
				{state.notes.length > 0 && !adding && add}
			</div>
			{adding && (
				<NoteForm
					change={change?.id === undefined ? change : undefined}
					regionId={id}
					onSave={onSave}
					onClose={() => setAdding(false)}
				/>
			)}
			{state.notes.length === 0 && !adding && (
				<EmptyState
					icon={<NotebookPenIcon />}
					title="No notes yet"
					description="Hephaestus writes a note when it learns something to remember. You can add one too, such as what you want to get better at."
					action={add}
				/>
			)}
			{state.notes.length > 0 && (
				<ItemGroup variant="outline" render={<ul />} aria-label="Notes">
					{state.notes.map((note, index) => (
						<NoteRow
							key={note.id}
							note={note}
							name={`note ${index + 1}`}
							change={change?.id === note.id ? change : undefined}
							busy={busy}
							regionId={id}
							onSave={onSave}
							onDelete={onDelete}
						/>
					))}
				</ItemGroup>
			)}
		</div>
	);
}

interface NoteRowProps extends Pick<PersonalNotesProps, "onSave" | "onDelete"> {
	note: PersonalNote;
	/** "note 2": what the row's actions are named after, because a note has no title. */
	name: string;
	change: NoteChange | undefined;
	/** A change of any note is in flight. */
	busy: boolean;
	/** Where focus goes when the control that had it leaves. */
	regionId: string;
}

function NoteRow({ note, name, change, busy, regionId, onSave, onDelete }: NoteRowProps) {
	const deleteRef = useFocusOnLeave(regionId);
	const [editing, setEditing] = useState(false);
	const [confirming, setConfirming] = useState(false);
	if (editing) {
		return (
			<Item render={<li />} variant="row">
				<ItemContent>
					<NoteForm
						note={note}
						change={change}
						regionId={regionId}
						onSave={onSave}
						onClose={() => setEditing(false)}
					/>
				</ItemContent>
			</Item>
		);
	}
	return (
		<Item render={<li />} variant="row" aria-busy={change?.pending}>
			<ItemContent>
				<p className="wrap-anywhere whitespace-pre-wrap">{note.text}</p>
				<ItemDescription>{note.own ? "Written by you" : "Written by Hephaestus"}</ItemDescription>
				{change?.action === "delete" && change.error !== undefined && (
					<QueryErrorAlert error={change.error} title="We could not delete your note" />
				)}
			</ItemContent>
			<ItemActions>
				<Button
					variant="outline"
					size="sm"
					aria-label={`Edit ${name}`}
					disabled={busy}
					onClick={() => setEditing(true)}
				>
					Edit
				</Button>
				<Button
					ref={deleteRef}
					variant="ghost"
					size="sm"
					aria-label={`Delete ${name}`}
					disabled={busy}
					onClick={() => setConfirming(true)}
				>
					Delete
				</Button>
			</ItemActions>
			<AlertDialog open={confirming} onOpenChange={setConfirming}>
				<ConfirmDialogContent
					title="Delete this note?"
					description="Hephaestus no longer has the note for later answers. You cannot undo this."
					confirmLabel="Delete note"
					confirmVariant="destructive"
					onConfirm={() => onDelete(note)}
				/>
			</AlertDialog>
		</Item>
	);
}

interface NoteFormProps extends Pick<PersonalNotesProps, "onSave"> {
	/** The note to change. Absent for a new note. */
	note?: PersonalNote;
	change: NoteChange | undefined;
	regionId: string;
	onClose: () => void;
}

function NoteForm({ note, change, regionId, onSave, onClose }: NoteFormProps) {
	const cancelRef = useFocusOnLeave(regionId);
	const saveRef = useFocusOnLeave(regionId);
	const [text, setText] = useState(note?.text ?? "");
	const [startedFrom] = useState(note?.revision);
	const pending = change?.pending === true;
	const ready = text.trim().length > 0 && text !== note?.text;
	// Hephaestus can change a note while the reader edits it. Save then replaces what it wrote.
	const changedMeanwhile = note !== undefined && note.revision !== startedFrom;
	return (
		<form
			className="flex w-full flex-col gap-3"
			aria-busy={pending}
			onSubmit={(event) => {
				event.preventDefault();
				if (!ready || pending) {
					return;
				}
				void onSave(text.trim(), note).then((saved) => {
					if (saved) {
						onClose();
					}
				});
			}}
		>
			<Field>
				<FieldLabel>{note === undefined ? "New note" : "Note"}</FieldLabel>
				<Textarea
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just opened this form to write in it, and the button that opened it is gone.
					autoFocus
					rows={4}
					required
					maxLength={NOTE_MAX_LENGTH}
					disabled={pending}
					value={text}
					onChange={(event) => setText(event.target.value)}
				/>
				{changedMeanwhile && (
					<FieldDescription>
						This note changed while you edited it. It now says: “{note.text}” Save replaces that
						text with yours.
					</FieldDescription>
				)}
			</Field>
			{change?.action === "save" && change.error !== undefined && (
				<QueryErrorAlert error={change.error} title="We could not save your note" />
			)}
			<div className="flex flex-wrap justify-end gap-2">
				<Button
					ref={cancelRef}
					type="button"
					variant="outline"
					size="sm"
					disabled={pending}
					onClick={onClose}
				>
					Cancel
				</Button>
				<Button ref={saveRef} pending={pending} type="submit" size="sm" disabled={!ready}>
					Save note
				</Button>
			</div>
		</form>
	);
}
