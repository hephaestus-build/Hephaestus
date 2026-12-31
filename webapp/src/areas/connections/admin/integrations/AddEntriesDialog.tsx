import { matchRanges } from "@ui-sdk/core/text-match";
import { CheckIcon, LockIcon } from "lucide-react";
import { type ReactNode, useId, useState } from "react";
import type { PanelState } from "@/lib/panel-state";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { SearchInput } from "@/components/ui/input-group";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { Skeleton } from "@/components/ui/skeleton";
import { problemDetailOf } from "@/lib/problem-detail";

/** The server takes this many entries in one request. */
const BATCH = 20;

/** One entry that the connection can read and does not include. */
export interface EntryCandidate {
	/** The tool's own id. */
	nativeId: string;
	name: string;
}

/** The server's answer for one entry. A refusal says why it was not included. */
export interface IncludedEntry {
	nativeId: string;
	refusal?: string;
}

/** The entries to choose from, read while the dialog is open. */
export type EntryCandidates = PanelState<{ items: readonly EntryCandidate[] }>;

/** The words and marks of one tool's entries. */
export interface EntryWords {
	noun: { one: string; many: string };
	/** The tool's name. */
	tool: string;
	/** What including an entry does. */
	description: ReactNode;
	/** Why the list is empty, and how to add to it in the tool. */
	emptyDescription: ReactNode;
	renderIcon: (candidate: EntryCandidate) => ReactNode;
}

export interface AddEntriesDialogProps {
	candidates: EntryCandidates;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Resolves with one result for each entry. */
	onInclude: (nativeIds: readonly string[]) => Promise<readonly IncludedEntry[]>;
}

export function AddEntriesDialog({
	noun,
	tool,
	description,
	emptyDescription,
	renderIcon,
	candidates,
	open,
	onOpenChange,
	onInclude,
}: AddEntriesDialogProps & EntryWords) {
	const [selection, setSelectedIds] = useState<readonly string[]>([]);
	const [submitting, setSubmitting] = useState(false);
	const [submitError, setSubmitError] = useState<string | null>(null);
	const [refusals, setRefusals] = useState<readonly IncludedEntry[]>([]);

	// Recheck a draft against the latest read.
	const available =
		candidates.status === "ready"
			? new Set(candidates.items.map((item) => item.nativeId))
			: undefined;
	const selectedIds = submitting
		? selection
		: selection.filter((id) => available?.has(id) === true);
	const canSubmit = selectedIds.length > 0 && !submitting;

	function handleOpenChange(next: boolean) {
		if (!next) {
			setSelectedIds([]);
			setSubmitting(false);
			setSubmitError(null);
			setRefusals([]);
		}
		onOpenChange(next);
	}

	async function submit() {
		if (!canSubmit) {
			return;
		}
		setSubmitting(true);
		setSubmitError(null);
		setRefusals([]);
		let remaining = [...selectedIds];
		const refused: IncludedEntry[] = [];
		try {
			for (let start = 0; start < selectedIds.length; start += BATCH) {
				const results = await onInclude(selectedIds.slice(start, start + BATCH));
				refused.push(...results.filter((result) => result.refusal !== undefined));
				const answered = new Set(results.map((result) => result.nativeId));
				remaining = remaining.filter((id) => !answered.has(id));
			}
		} catch (error) {
			setSubmitError(problemDetailOf(error));
		}
		setSubmitting(false);
		// A refused entry stays selected under its reason. What was included leaves the list.
		const kept = [...refused.map((result) => result.nativeId), ...remaining];
		if (kept.length === 0) {
			handleOpenChange(false);
			return;
		}
		setSelectedIds(kept);
		setRefusals(refused);
	}

	const total = selectedIds.length;

	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				if (!next && submitting) {
					details.cancel();
					return;
				}
				handleOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-lg" showCloseButton={!submitting}>
				<DialogHeader>
					<DialogTitle>Add {noun.many}</DialogTitle>
					<DialogDescription render={<div className="space-y-2" />}>
						{description}
					</DialogDescription>
				</DialogHeader>

				<form
					className="min-w-0"
					onSubmit={(e) => {
						e.preventDefault();
						void submit();
					}}
				>
					<EntryPicker
						noun={noun}
						tool={tool}
						emptyDescription={emptyDescription}
						renderIcon={renderIcon}
						state={candidates}
						selectedIds={selectedIds}
						onSelectedIdsChange={setSelectedIds}
						disabled={submitting}
					/>

					<div aria-live="polite" className="mt-3 min-h-5 space-y-1 text-sm">
						{!submitting && submitError !== null && (
							<p className="text-destructive">{submitError}</p>
						)}
						{!submitting &&
							refusals.map((refusal) => (
								<p key={refusal.nativeId} className="text-destructive">
									{nameOf(candidates, refusal.nativeId)}: {refusal.refusal}
								</p>
							))}
					</div>

					<DialogFooter className="mt-3">
						<DialogClose render={<Button type="button" variant="outline" disabled={submitting} />}>
							Cancel
						</DialogClose>
						<Button pending={submitting} type="submit" disabled={!canSubmit}>
							{submitting
								? "Adding…"
								: `Add ${total > 0 ? `${total} ` : ""}${total === 1 ? noun.one : noun.many}`}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	);
}

function nameOf(candidates: EntryCandidates, nativeId: string) {
	const items = candidates.status === "ready" ? candidates.items : [];
	return items.find((item) => item.nativeId === nativeId)?.name ?? nativeId;
}

interface EntryPickerProps extends Omit<EntryWords, "description"> {
	state: EntryCandidates;
	selectedIds: readonly string[];
	onSelectedIdsChange: (ids: readonly string[]) => void;
	disabled: boolean;
}

function EntryPicker({
	noun,
	tool,
	emptyDescription,
	renderIcon,
	state,
	selectedIds,
	onSelectedIdsChange,
	disabled,
}: EntryPickerProps): ReactNode {
	const searchId = useId();
	const countId = useId();
	const [query, setQuery] = useState("");
	if (state.status === "loading") {
		return (
			<div className="space-y-2">
				<Skeleton className="h-9 w-full" />
				<Skeleton className="h-9 w-full" />
				<Skeleton className="h-9 w-full" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title={`Couldn’t load ${noun.many} from ${tool}`}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.items.length === 0) {
		return (
			<EmptyState
				icon={<LockIcon />}
				title={`No ${noun.many} to add`}
				description={emptyDescription}
			/>
		);
	}
	const term = query.trim();
	const shown = term
		? state.items.filter(
				(candidate) =>
					matchRanges(`${candidate.name} ${candidate.nativeId}`, term, "contains").length > 0,
			)
		: state.items;
	const hidden =
		selectedIds.length - shown.filter((item) => selectedIds.includes(item.nativeId)).length;
	return (
		<div className="rounded-lg border">
			<div className="p-1 pb-0">
				<SearchInput
					variant="soft"
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- Narrowing the candidate list by typing is the only way through this dialog, so it opens onto the search box.
					autoFocus
					placeholder={`Search ${noun.many}…`}
					value={query}
					onValueChange={setQuery}
					disabled={disabled}
					aria-label={`Search ${tool} ${noun.many}`}
					id={searchId}
					aria-describedby={countId}
				/>
			</div>
			<output
				id={countId}
				htmlFor={searchId}
				className={term ? "block px-3 py-2 text-xs text-muted-foreground" : "sr-only"}
			>
				{shown.length === 0
					? `No matching ${noun.many}`
					: `${shown.length} ${shown.length === 1 ? noun.one : noun.many}`}
				{hidden > 0 && ` · ${hidden} selected outside this search`}
			</output>
			{shown.length > 0 && (
				<Listbox
					aria-label={`${tool} ${noun.many}`}
					value={selectedIds}
					onValueChange={onSelectedIdsChange}
					disabled={disabled}
				>
					{shown.map((candidate) => (
						<ListboxItem key={candidate.nativeId} value={candidate.nativeId} label={candidate.name}>
							<span
								aria-hidden="true"
								className="flex size-4 shrink-0 items-center justify-center rounded-xs border border-control-edge"
							>
								{selectedIds.includes(candidate.nativeId) && <CheckIcon className="size-3.5" />}
							</span>
							{renderIcon(candidate)}
							<span className="min-w-0 flex-1 truncate text-sm font-medium">{candidate.name}</span>
						</ListboxItem>
					))}
				</Listbox>
			)}
		</div>
	);
}
