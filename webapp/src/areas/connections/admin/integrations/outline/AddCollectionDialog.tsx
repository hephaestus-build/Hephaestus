import { matchRanges } from "@ui-sdk/core/text-match";
import { CheckIcon, LockIcon } from "lucide-react";
import { type ReactNode, useId, useState } from "react";
import { useScopeGlyph } from "@/integrations/registry";
import type { PanelState } from "@/lib/panel-state";

import type { OutlineCollectionCandidate } from "@/api/types.gen";
import { OUTLINE_COLLECTION_READERS } from "@/areas/connections/admin/integrations/outline/outline-collection-readers";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { SearchInput } from "@/components/ui/input-group";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { Skeleton } from "@/components/ui/skeleton";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

/** The collections Outline lists for the token, read while the dialog is open. */
export type CollectionCandidates = PanelState<{ items: readonly OutlineCollectionCandidate[] }>;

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
	const [selection, setSelectedIds] = useState<readonly string[]>([]);
	const [submitting, setSubmitting] = useState(false);
	const [submitError, setSubmitError] = useState<string | null>(null);
	const [registered, setRegistered] = useState(0);

	// Recheck a draft against the latest read. Once submitted, progress counts the original batch.
	const available =
		candidates.status === "ready"
			? new Set(
					candidates.items.flatMap((item) => (item.alreadyMirrored ? [] : [item.collectionId])),
				)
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
						state={candidates}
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
	state: CollectionCandidates;
	selectedIds: readonly string[];
	onSelectedIdsChange: (ids: readonly string[]) => void;
	disabled: boolean;
}

function CollectionPicker({
	state,
	selectedIds,
	onSelectedIdsChange,
	disabled,
}: CollectionPickerProps): ReactNode {
	const CollectionIcon = useScopeGlyph("OUTLINE");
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
				title="We could not reach Outline"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.items.length === 0) {
		return (
			<EmptyState
				icon={<LockIcon />}
				title="This token cannot see any collections"
				description={
					<>
						Outline only returns the collections its API key’s user is a member of. In Outline, open
						the collection, choose <strong>Members</strong>, and add the bot user that owns this
						key. Then reopen this dialog.
					</>
				}
			/>
		);
	}
	if (state.items.every((candidate) => candidate.alreadyMirrored)) {
		return (
			<EmptyState
				icon={<CollectionIcon aria-hidden />}
				title="Every visible collection is already mirrored"
				description="Grant the bot user access to another collection in Outline to mirror more."
			/>
		);
	}
	const term = query.trim();
	const shown = term
		? state.items.filter(
				(candidate) => matchRanges(searchTextOf(candidate), term, "contains").length > 0,
			)
		: state.items;
	const hidden =
		selectedIds.length - shown.filter((item) => selectedIds.includes(item.collectionId)).length;
	return (
		<div className="rounded-lg border">
			<div className="p-1 pb-0">
				<SearchInput
					variant="soft"
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- Narrowing the candidate list by typing is the only way through this dialog, so it opens onto the search box.
					autoFocus
					placeholder="Search collections…"
					value={query}
					onValueChange={setQuery}
					disabled={disabled}
					aria-label="Search Outline collections"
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
					? "No collections match your search."
					: `${shown.length} ${shown.length === 1 ? "collection" : "collections"}`}
				{hidden > 0 && ` · ${hidden} selected outside this search`}
			</output>
			{shown.length > 0 && (
				<Listbox
					aria-label="Outline collections"
					value={selectedIds}
					onValueChange={onSelectedIdsChange}
					disabled={disabled}
				>
					{shown.map((candidate) => {
						const label = labelOf(candidate);
						const checked =
							candidate.alreadyMirrored || selectedIds.includes(candidate.collectionId);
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
								<OutlineCollectionIcon
									name={candidate.name}
									icon={candidate.icon}
									color={candidate.color}
								/>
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
			)}
		</div>
	);
}
