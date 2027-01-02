import { useId, useState } from "react";
import type { LearningRef, ManagedLearningEntry } from "@/api/types.gen";

import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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
import { Field, FieldGroup, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { SearchInput } from "@/components/ui/input-group";

import { findsAll, typePlural } from "./entry-words";
import { LEARNING_STATE_DEFS } from "./manage-words";
import { linkChoices } from "./what-helps";

/** A list as the admin saw it, and as it is to be. The server refuses the change when `from` is no longer true. */
export interface ListChange {
	from: string[];
	to: string[];
}

/** Which of the two lists of links of an entry. */
export type LinkSide = "helpsWith" | "helpedBy";

export interface EntryLinksDialogProps {
	/** The entry whose links the admin chooses. `null` in an open dialog: somebody deleted it meanwhile. */
	entry: ManagedLearningEntry | null;
	side: LinkSide;
	/** Every entry of the workspace. The dialog offers those that the link allows. */
	entries: readonly ManagedLearningEntry[];
	open: boolean;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/** Answers whether the change is saved. A refused change keeps the dialog open with the choice. */
	onSubmit: (entry: ManagedLearningEntry, change: ListChange) => Promise<boolean>;
}

/**
 * What one entry helps with, or what helps with it: any number, also none. One Save is one write, so
 * a move from one place to another cannot stop half way.
 */
export function EntryLinksDialog({ entry, open, onOpenChange, ...form }: EntryLinksDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				// A save on its way owns the dialog until its answer: a refusal needs the choice.
				if (!next && form.pending) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-lg" showCloseButton={!form.pending}>
				{entry === null ? (
					<DialogHeader>
						<DialogTitle>This is no longer here</DialogTitle>
						<DialogDescription>It was deleted, so it has no links to change.</DialogDescription>
					</DialogHeader>
				) : (
					<LinksForm
						key={`${entry.key} ${form.side}`}
						entry={entry}
						onOpenChange={onOpenChange}
						{...form}
					/>
				)}
			</DialogContent>
		</Dialog>
	);
}

const NO_EDITS = { added: [], removed: [] };

function LinksForm({
	entry,
	side,
	entries,
	pending,
	onOpenChange,
	onSubmit,
}: Omit<EntryLinksDialogProps, "open" | "entry"> & { entry: ManagedLearningEntry }) {
	const saved = entry[side].map(({ key }) => key);
	// Only what this admin ticked and unticked: a link that another admin makes meanwhile stays.
	const [edits, setEdits] = useState<{ added: string[]; removed: string[] }>(NO_EDITS);
	const chosen = [
		...saved.filter((key) => !edits.removed.includes(key)),
		...edits.added.filter((key) => !saved.includes(key)),
	];
	const unchanged = chosen.length === saved.length && saved.every((key) => chosen.includes(key));

	const save = async () => {
		if (unchanged || (await onSubmit(entry, { from: saved, to: chosen }))) {
			onOpenChange(false);
		}
	};

	return (
		<DialogForm
			onSubmit={(event) => {
				event.preventDefault();
				void save();
			}}
		>
			<DialogHeader>
				<DialogTitle>
					{side === "helpsWith"
						? `What “${entry.name}” helps with`
						: `What helps with “${entry.name}”`}
				</DialogTitle>
				<DialogDescription>
					{side === "helpsWith"
						? "Members find it on the page of each one that you choose."
						: "Members find each one on this page. What you add stands at the end."}
				</DialogDescription>
			</DialogHeader>
			<DialogBody className="py-1">
				<EntryChoice
					choices={linkChoices(entry, side, entries)}
					chosen={chosen}
					disabled={pending}
					onChange={(next) =>
						setEdits({
							added: next.filter((key) => !saved.includes(key)),
							removed: saved.filter((key) => !next.includes(key)),
						})
					}
				/>
			</DialogBody>
			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
					Cancel
				</DialogClose>
				<Button
					pending={pending}
					type="submit"
					className="min-w-20"
					disabled={pending}
					data-agent-confirm={`Sets what ${entry.name} is linked with.`}
				>
					{pending ? "Saving…" : "Save"}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}

/** A list of this size fits the dialog without a search. */
const SEARCH_FROM = 9;

export interface EntryChoiceProps {
	choices: readonly LearningRef[];
	/** The keys, in the order of the links. A new one goes to the end. */
	chosen: string[];
	disabled: boolean;
	onChange: (chosen: string[]) => void;
}

/** Entries to tick, grouped by type, with a search when there are many. */
export function EntryChoice({ choices, chosen, disabled, onChange }: EntryChoiceProps) {
	const id = useId();
	const [search, setSearch] = useState("");
	const types = [...new Set(choices.map(({ type }) => type))];
	const groups = types
		.map((type) => ({
			type,
			entries: choices.filter((entry) => entry.type === type && findsAll(search, [entry.name])),
		}))
		.filter(({ entries }) => entries.length > 0);
	if (choices.length === 0) {
		return <p className="text-sm text-muted-foreground">There is nothing to choose yet.</p>;
	}
	return (
		<FieldGroup>
			{choices.length >= SEARCH_FROM && (
				<SearchInput
					aria-label="Search by name"
					placeholder="Search by name"
					value={search}
					onValueChange={setSearch}
				/>
			)}
			{groups.length === 0 && (
				<p role="status" className="text-sm text-muted-foreground">
					Nothing has this in its name.
				</p>
			)}
			{groups.map(({ type, entries }) => (
				<FieldSet key={type}>
					<FieldLegend variant="label">{typePlural(type)}</FieldLegend>
					<FieldGroup className="gap-3">
						{entries.map((entry) => {
							const checkboxId = `${id}-${entry.key}`;
							return (
								<Field key={entry.key} orientation="horizontal">
									<Checkbox
										id={checkboxId}
										checked={chosen.includes(entry.key)}
										disabled={disabled}
										onCheckedChange={(checked) =>
											onChange(
												checked
													? [...chosen, entry.key]
													: chosen.filter((key) => key !== entry.key),
											)
										}
									/>
									<FieldLabel htmlFor={checkboxId} className="font-normal">
										{entry.name}
									</FieldLabel>
									{entry.state !== "ACTIVE" && (
										<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, entry.state)} />
									)}
								</Field>
							);
						})}
					</FieldGroup>
				</FieldSet>
			))}
		</FieldGroup>
	);
}
