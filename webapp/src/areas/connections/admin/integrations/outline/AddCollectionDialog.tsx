import { CheckIcon, LibraryIcon, LockIcon, SearchIcon } from "lucide-react";
import { type ReactNode, useId, useState } from "react";

import type { OutlineCollectionCandidate } from "@/api/types.gen";
import { OUTLINE_COLLECTION_READERS } from "@/areas/connections/admin/integrations/outline/outline-collection-readers";
import { OutlineCollectionIcon } from "@/areas/connections/admin/integrations/outline/OutlineCollectionIcon";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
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
import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { Skeleton } from "@/components/ui/skeleton";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

/** The collections Outline lists for the token, read while the dialog is open. */
export interface CollectionCandidates {
	items?: readonly OutlineCollectionCandidate[];
	loading: boolean;
	/** The read failed. */
	error?: unknown;
	onRetry: () => void;
	pending: boolean;
}

export interface AddCollectionDialogProps {
	candidates: CollectionCandidates;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	onRegister: (input: { collectionId: string }) => Promise<void> | void;
}

function labelOf(candidate: OutlineCollectionCandidate) {
	return candidate.name ?? candidate.collectionId;
}

function searchTextOf(candidate: OutlineCollectionCandidate) {
	return `${labelOf(candidate)} ${candidate.urlId ?? ""} ${candidate.collectionId}`;
}

export function AddCollectionDialog({
	candidates,
	open,
	onOpenChange,
	onRegister,
}: AddCollectionDialogProps) {
	const [selectedIds, setSelectedIds] = useState<readonly string[]>([]);
	const [submitting, setSubmitting] = useState(false);
	const [submitError, setSubmitError] = useState<string | null>(null);
	const [registered, setRegistered] = useState(0);

	const all = candidates.items ?? [];
	const canSubmit = selectedIds.length > 0 && !submitting;

	function handleOpenChange(next: boolean) {
		if (!next) {
			setSelectedIds([]);
			setSubmitting(false);
			setSubmitError(null);
			setRegistered(0);
		}
		onOpenChange(next);
	}

	async function submit() {
		if (!canSubmit) {
			return;
		}
		setSubmitting(true);
		setSubmitError(null);
		setRegistered(0);
		let remaining = [...selectedIds];
		try {
			for (const collectionId of selectedIds) {
				await onRegister({ collectionId });
				remaining = remaining.filter((id) => id !== collectionId);
				setRegistered((done) => done + 1);
			}
			handleOpenChange(false);
		} catch (error) {
			setSelectedIds(remaining);
			setSubmitError(problemDetailOf(error));
		}
		setSubmitting(false);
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
					<DialogTitle>Add collections to mirror</DialogTitle>
					<DialogDescription render={<div className="space-y-2" />}>
						<p>
							Select the Outline collections that Hephaestus should mirror. It reads only the
							documents of these collections.
						</p>
						<p>{OUTLINE_COLLECTION_READERS}</p>
						<p>
							When a document in another collection changes, Outline still sends Hephaestus the
							complete document. Hephaestus keeps only the event, the IDs and the times.
						</p>
					</DialogDescription>
				</DialogHeader>

				<form
					className="min-w-0"
					onSubmit={(e) => {
						e.preventDefault();
						void submit();
					}}
				>
					<CollectionPicker
						candidates={all}
						loading={candidates.loading}
						error={candidates.error}
						onRetry={candidates.onRetry}
						pending={candidates.pending}
						selectedIds={selectedIds}
						onSelectedIdsChange={setSelectedIds}
						disabled={submitting}
					/>

					<div aria-live="polite" className="mt-3 min-h-5 text-sm">
						{submitting && total > 0 && (
							<p className="text-muted-foreground">
								Adding {Math.min(registered + 1, total)} of {total}…
							</p>
						)}
						{!submitting && hasText(submitError) && (
							<p className="text-destructive">{submitError}</p>
						)}
					</div>

					<DialogFooter className="mt-3">
						<DialogClose render={<Button type="button" variant="outline" disabled={submitting} />}>
							Cancel
						</DialogClose>
						<Button pending={submitting} type="submit" disabled={!canSubmit}>
							{submitting
								? "Adding…"
								: `Add ${total > 0 ? `${total} ` : ""}collection${total === 1 ? "" : "s"}`}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	);
}

interface CollectionPickerProps {
	candidates: readonly OutlineCollectionCandidate[];
	loading: boolean;
	error: unknown;
	onRetry: () => void;
	pending: boolean;
	selectedIds: readonly string[];
	onSelectedIdsChange: (ids: readonly string[]) => void;
	disabled: boolean;
}

function CollectionPicker({
	candidates,
	loading,
	error,
	onRetry,
	pending,
	selectedIds,
	onSelectedIdsChange,
	disabled,
}: CollectionPickerProps): ReactNode {
	const listId = useId();
	const [query, setQuery] = useState("");
	if (loading) {
		return (
			<div className="space-y-2">
				<Skeleton className="h-9 w-full" />
				<Skeleton className="h-9 w-full" />
				<Skeleton className="h-9 w-full" />
			</div>
		);
	}
	if (error !== undefined) {
		return (
			<QueryErrorAlert
				error={error}
				title="We could not reach Outline"
				pending={pending}
				onRetry={onRetry}
			/>
		);
	}
	if (candidates.length === 0) {
		return (
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<LockIcon />
					</EmptyMedia>
					<EmptyTitle>This token cannot see any collections</EmptyTitle>
					<EmptyDescription>
						Outline only returns the collections its API key’s user is a member of. In Outline, open
						the collection, choose <strong>Members</strong>, and add the bot user that owns this
						key. Then reopen this dialog.
					</EmptyDescription>
				</EmptyHeader>
			</Empty>
		);
	}
	if (candidates.every((candidate) => candidate.alreadyMirrored)) {
		return (
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<LibraryIcon />
					</EmptyMedia>
					<EmptyTitle>Every visible collection is already mirrored</EmptyTitle>
					<EmptyDescription>
						Grant the bot user access to another collection in Outline to mirror more.
					</EmptyDescription>
				</EmptyHeader>
			</Empty>
		);
	}
	const shown = candidates.filter((candidate) => matches(searchTextOf(candidate), query));
	return (
		<div className="rounded-lg border">
			<div className="p-1 pb-0">
				<InputGroup variant="soft">
					<InputGroupInput
						// oxlint-disable-next-line jsx-a11y/no-autofocus -- Narrowing the candidate list by typing is the only way through this dialog, so it opens onto the search box.
						autoFocus
						type="search"
						placeholder="Search collections…"
						value={query}
						onChange={(event) => setQuery(event.target.value)}
						disabled={disabled}
						aria-label="Search Outline collections"
						aria-controls={listId}
					/>
					<InputGroupAddon>
						<SearchIcon className="size-4 shrink-0 opacity-50" />
					</InputGroupAddon>
				</InputGroup>
			</div>
			{shown.length === 0 && (
				<p className="py-6 text-center text-sm text-muted-foreground">
					No collections match your search.
				</p>
			)}
			<Listbox
				id={listId}
				aria-label="Outline collections"
				value={selectedIds}
				onValueChange={onSelectedIdsChange}
				disabled={disabled}
			>
				{shown.map((candidate) => {
					const label = labelOf(candidate);
					const checked = candidate.alreadyMirrored || selectedIds.includes(candidate.collectionId);
					return (
						<ListboxItem
							key={candidate.collectionId}
							value={candidate.collectionId}
							label={label}
							disabled={candidate.alreadyMirrored}
						>
							<span
								aria-hidden="true"
								className="flex size-4 shrink-0 items-center justify-center rounded-xs border border-control-edge"
							>
								{checked && <CheckIcon className="size-3.5" />}
							</span>
							<OutlineCollectionIcon icon={candidate.icon} color={candidate.color} />
							<span className="min-w-0 flex-1">
								<span className="block truncate text-sm font-medium">{label}</span>
								{hasText(candidate.urlId) && (
									<span className="block truncate font-mono text-xs text-muted-foreground">
										{candidate.urlId}
									</span>
								)}
							</span>
							{candidate.alreadyMirrored && <Badge variant="outline">Already mirrored</Badge>}
						</ListboxItem>
					);
				})}
			</Listbox>
		</div>
	);
}

/** Whether `text` contains `query`, ignoring case and accents. */
function matches(text: string, query: string) {
	return fold(text).includes(fold(query.trim()));
}

function fold(text: string) {
	return text.normalize("NFD").replaceAll(/\p{M}/gu, "").toLocaleLowerCase();
}
