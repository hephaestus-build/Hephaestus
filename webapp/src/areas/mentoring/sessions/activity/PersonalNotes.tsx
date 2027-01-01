import { InfoIcon, NotebookPenIcon, PlusIcon } from "lucide-react";
import { useId, useState } from "react";

import type { PersonalNote } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Item, ItemActions, ItemContent, ItemDescription, ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

/** The server's limit for the text of a note. */
const NOTE_MAX_LENGTH = 16_384;

/** The change of one note that is in flight or that failed. A new note has no id yet. */
export interface NoteChange {
	id: string | undefined;
	action: "save" | "delete";
	pending: boolean;
	error?: unknown;
}

/** The text for one note. A new note keeps its id over each try, so that a lost answer cannot add it twice. */
export interface NoteSave {
	id: string;
	text: string;
	/** The note that the text replaces, as the list has it now. Absent for a new note. */
	note?: PersonalNote;
}

export interface PersonalNotesProps {
	state: PanelState<{
		notes: PersonalNote[];
		/** The notes could not be read again, so the list shows the last read. */
		refreshFailure?: RefreshFailure;
		/** The server took a change after the last read, so the list does not show it. */
		isMissingSavedChange?: boolean;
	}>;
	change?: NoteChange;
	/** Resolves to whether the server took the text. */
	onSave: (save: NoteSave) => Promise<boolean>;
	onDelete: (note: PersonalNote) => void;
}

/** What the reader writes in the open form. It lives above the list, so that no read can remove it. */
interface Draft {
	/** The id that the words are saved under. */
	id: string;
	/** The note as it was when the reader opened it. Absent for a new note. */
	note?: PersonalNote;
	text: string;
	/** Whether this form sent its text. An error of an earlier form is not this form's error. */
	isSent: boolean;
}

/** The notes that Hephaestus and the reader keep for later answers, each with its own Edit and Delete. */
export function PersonalNotes({ state, change, onSave, onDelete }: PersonalNotesProps) {
	const id = useId();
	const [draft, setDraft] = useState<Draft>();
	const notes = state.status === "ready" ? state.notes : undefined;
	const edited = notes?.find((note) => note.id === draft?.note?.id);
	const isDeleted = notes !== undefined && draft?.note !== undefined && edited === undefined;
	const busy = change?.pending === true;
	const form = draft !== undefined && (
		<NoteForm
			draft={draft}
			current={edited}
			isDeleted={isDeleted}
			pending={change?.pending === true && change.action === "save"}
			error={draft.isSent && change?.action === "save" ? change.error : undefined}
			regionId={id}
			onTextChange={(text) => setDraft({ ...draft, text })}
			onSubmit={() => {
				// A note that is gone cannot take new text, so the words go into a new note.
				const saveId = isDeleted && draft.id === draft.note?.id ? crypto.randomUUID() : draft.id;
				setDraft({ ...draft, id: saveId, isSent: true });
				void onSave({
					id: saveId,
					text: draft.text.trim(),
					note: isDeleted ? undefined : (edited ?? draft.note),
				}).then((saved) => {
					if (saved) {
						setDraft(undefined);
					}
				});
			}}
			onClose={() => setDraft(undefined)}
		/>
	);
	const add = (
		<Button
			size="sm"
			disabled={busy}
			onClick={() => setDraft({ id: crypto.randomUUID(), text: "", isSent: false })}
		>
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
				{notes !== undefined && notes.length > 0 && draft === undefined && add}
			</div>
			{edited === undefined && form}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load your notes"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "loading" && (
				<LoadingRegion label="Loading notes…">
					<ItemGroup variant="outline" render={<ul />}>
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
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert
					title={
						state.isMissingSavedChange === true
							? "Your change is saved, but this list does not show it yet"
							: "Couldn’t refresh your notes"
					}
					{...state.refreshFailure}
				/>
			)}
			{notes?.length === 0 && draft === undefined && (
				<EmptyState
					icon={<NotebookPenIcon />}
					title="No notes yet"
					description="Hephaestus writes a note when it learns something to remember. You can add one too, such as what you want to get better at."
					action={add}
				/>
			)}
			{notes !== undefined && notes.length > 0 && (
				<ItemGroup variant="outline" render={<ul />} aria-label="Notes">
					{notes.map((note, index) =>
						note === edited ? (
							<Item key={note.id} render={<li />} variant="row">
								<ItemContent>{form}</ItemContent>
							</Item>
						) : (
							<NoteRow
								key={note.id}
								note={note}
								name={`note ${index + 1}`}
								change={change?.id === note.id ? change : undefined}
								disabled={busy || draft !== undefined}
								regionId={id}
								onEdit={() => setDraft({ id: note.id, note, text: note.text, isSent: false })}
								onDelete={onDelete}
							/>
						),
					)}
				</ItemGroup>
			)}
		</div>
	);
}

interface NoteRowProps extends Pick<PersonalNotesProps, "onDelete"> {
	note: PersonalNote;
	/** "note 2": what the row's actions are named after, because a note has no title. */
	name: string;
	change: NoteChange | undefined;
	/** A change is in flight, or a form is open whose words another form would replace. */
	disabled: boolean;
	/** Where focus goes when the control that had it leaves. */
	regionId: string;
	onEdit: () => void;
}

function NoteRow({ note, name, change, disabled, regionId, onEdit, onDelete }: NoteRowProps) {
	const deleteRef = useFocusOnLeave(regionId);
	const [confirming, setConfirming] = useState(false);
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
					disabled={disabled}
					onClick={onEdit}
				>
					Edit
				</Button>
				<Button
					ref={deleteRef}
					variant="ghost"
					size="sm"
					aria-label={`Delete ${name}`}
					disabled={disabled}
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

interface NoteFormProps {
	draft: Draft;
	/** The note as the list has it now. Absent for a new note and for a note that the list does not have. */
	current: PersonalNote | undefined;
	/** The list was read and no longer has the note that the reader changes. */
	isDeleted: boolean;
	pending: boolean;
	/** Why the server did not take the text that this form sent. */
	error: unknown;
	regionId: string;
	onTextChange: (text: string) => void;
	onSubmit: () => void;
	onClose: () => void;
}

function NoteForm({
	draft,
	current,
	isDeleted,
	pending,
	error,
	regionId,
	onTextChange,
	onSubmit,
	onClose,
}: NoteFormProps) {
	const cancelRef = useFocusOnLeave(regionId);
	const saveRef = useFocusOnLeave(regionId);
	const ready = draft.text.trim().length > 0 && (isDeleted || draft.text !== current?.text);
	const isChanged = current !== undefined && current.revision !== draft.note?.revision;
	return (
		<form
			className="flex w-full flex-col gap-3"
			aria-busy={pending}
			onSubmit={(event) => {
				event.preventDefault();
				if (ready && !pending) {
					onSubmit();
				}
			}}
		>
			<Field>
				<FieldLabel>{draft.note === undefined ? "New note" : "Note"}</FieldLabel>
				<Textarea
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader just opened this form to write in it, and the button that opened it is gone.
					autoFocus
					rows={4}
					required
					maxLength={NOTE_MAX_LENGTH}
					disabled={pending}
					value={draft.text}
					onChange={(event) => onTextChange(event.target.value)}
				/>
			</Field>
			{/* Hephaestus can change or delete a note while the reader edits it. */}
			{isChanged && (
				<Alert variant="warning" urgent>
					<InfoIcon />
					<AlertTitle>This note changed while you edited it</AlertTitle>
					<AlertDescription>
						It now says: “{current.text}” Save replaces that text with yours.
					</AlertDescription>
				</Alert>
			)}
			{isDeleted && (
				<Alert variant="warning" urgent>
					<InfoIcon />
					<AlertTitle>This note was deleted while you edited it</AlertTitle>
					<AlertDescription>Save keeps your words as a new note.</AlertDescription>
				</Alert>
			)}
			{/* The server refuses text for an older note with a conflict, and the alert above says what to do about it. */}
			{error !== undefined && !((isChanged || isDeleted) && problemStatusOf(error) === 409) && (
				<QueryErrorAlert error={error} title="We could not save your note" />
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
