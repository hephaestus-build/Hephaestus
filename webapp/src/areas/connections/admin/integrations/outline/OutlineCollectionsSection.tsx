import { PlusIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { useScopeGlyph } from "@/integrations/registry";

import type { OutlineCollection, UpdateOutlineCollectionStateRequest } from "@/api/types.gen";
import { swallow } from "@/areas/connections/admin/integrations/swallow";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { AddCollectionDialog, type CollectionCandidates } from "./AddCollectionDialog";
import { OutlineCollectionRow } from "./OutlineCollectionRow";
import { RemoveCollectionAlertDialog } from "./RemoveCollectionAlertDialog";

/** Takes focus when a removed collection takes its row. */
const COLLECTIONS_HEADING_ID = "mirrored-collections-heading";

/** Shared by the loading and loaded states so the header doesn't materialise on resolve. */
function CollectionsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead>Collection</TableHead>
				<TableHead>State</TableHead>
				<TableHead>Sync</TableHead>
				<TableHead className="w-0 text-right">
					<span className="sr-only">Actions</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

export interface OutlineCollectionsSectionProps {
	collections: OutlineCollection[];
	state: RetainedReadState;
	/** Register a collection for mirroring (lands ENABLED + PENDING). Resolves on success,
	 * rejects to keep the add dialog open. */
	onRegisterCollection: (input: { collectionId: string }) => Promise<void> | void;
	/** Drive pause / resume via the target mirror state. */
	onUpdateCollectionState: (input: {
		collectionId: string;
		state: UpdateOutlineCollectionStateRequest["state"];
	}) => Promise<void> | void;
	/** Remove the collection and erase its mirrored documents. Resolves on success, rejects to
	 * keep the confirm dialog open. */
	onRemoveCollection: (input: { collectionId: string }) => Promise<void> | void;
	/** The Add collections dialog is open. The route reads the candidates only while it is. */
	addOpen: boolean;
	onAddOpenChange: (open: boolean) => void;
	collectionCandidates: CollectionCandidates;
}

/**
 * A listed collection with its Remove confirmation. The confirmation lives as long as the row, so it
 * names the collection as the current list reads it. When the row leaves the list, as a refused read
 * clears it, the confirmation and its pending answer go with it, and a later read does not reopen it.
 */
function MirroredCollection({
	collection,
	onUpdateCollectionState,
	onRemoveCollection,
}: Pick<OutlineCollectionsSectionProps, "onUpdateCollectionState" | "onRemoveCollection"> & {
	collection: OutlineCollection;
}) {
	const [removing, setRemoving] = useState(false);
	return (
		<OutlineCollectionRow
			collection={collection}
			onPause={(c) =>
				swallow(
					onUpdateCollectionState({
						collectionId: c.collectionId,
						state: "PAUSED",
					}),
				)
			}
			onResume={(c) =>
				swallow(
					onUpdateCollectionState({
						collectionId: c.collectionId,
						state: "ENABLED",
					}),
				)
			}
			onRemove={() => setRemoving(true)}
			removalDialog={
				<RemoveCollectionAlertDialog
					collection={collection}
					open={removing}
					onOpenChange={setRemoving}
					onConfirm={onRemoveCollection}
					removedFocusId={COLLECTIONS_HEADING_ID}
				/>
			}
		/>
	);
}

/**
 * Admin surface for the mirrored-collections plane: which Outline collections are mirrored, the
 * outcome of their last pass, and their lifecycle (add → pause ⇄ resume → remove + erase). Rendered
 * only while an Outline connection is active. Pure: all data + mutations live in the container.
 *
 * <p>Management only. Per-collection document counts and freshness belong to the shared
 * `WorkspaceSyncResourcesTable` the Outline page mounts above this card — see {@link OutlineCollectionRow}
 * for why they are not duplicated here.
 */
export function OutlineCollectionsSection({
	collections,
	state,
	onRegisterCollection,
	onUpdateCollectionState,
	onRemoveCollection,
	addOpen,
	onAddOpenChange,
	collectionCandidates,
}: OutlineCollectionsSectionProps) {
	const CollectionIcon = useScopeGlyph("OUTLINE");
	const hasCollections = collections.length > 0;
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="The mirrored collections may be out of date" {...refreshFailure} />
	);

	let content: ReactNode;
	if (state.status === "loading") {
		content = (
			<Table aria-busy aria-label="Outline collections">
				<CollectionsTableHeader />
				<TableSkeleton columns={["w-36", "w-16", "w-20", null]} rows={3} />
			</Table>
		);
	} else if (state.status === "error") {
		content = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the mirrored collections"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (hasCollections) {
		content = (
			<>
				{refreshAlert}
				<Table aria-label="Outline collections">
					<CollectionsTableHeader />
					<TableBody>
						{collections.map((collection) => (
							<MirroredCollection
								key={collection.collectionId}
								collection={collection}
								onUpdateCollectionState={onUpdateCollectionState}
								onRemoveCollection={onRemoveCollection}
							/>
						))}
					</TableBody>
				</Table>
			</>
		);
	} else {
		content = (
			<>
				{refreshAlert}
				<EmptyState
					variant="plain"
					icon={<CollectionIcon aria-hidden />}
					title="No collections mirrored yet"
					description="Add the Outline collections that Hephaestus may use in its answers to members. It reads only the collections you add."
					action={
						<Button size="sm" onClick={() => onAddOpenChange(true)}>
							<PlusIcon className="size-4" />
							Add collection
						</Button>
					}
				/>
			</>
		);
	}

	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<CardTitle
						id={COLLECTIONS_HEADING_ID}
						tabIndex={-1}
						render={<h2>Mirrored collections</h2>}
					/>
					<CardDescription>
						Documents in mirrored collections are kept in sync, and Hephaestus can use them in its
						answers to every member of this workspace. A review of a document records its
						observations on the author’s Practices page. Hephaestus writes no feedback about a
						document and posts nothing in Outline. Pausing a collection{" "}
						<strong>freezes syncing but keeps its documents</strong>
						{". "}Removing it <strong>erases every mirrored document</strong> from Hephaestus.
					</CardDescription>
					<CardAction>
						<Button size="sm" onClick={() => onAddOpenChange(true)}>
							<PlusIcon className="size-4" />
							Add collection
						</Button>
					</CardAction>
				</CardHeader>

				<CardContent className="space-y-4">{content}</CardContent>
			</Card>

			<AddCollectionDialog
				candidates={collectionCandidates}
				open={addOpen}
				onOpenChange={onAddOpenChange}
				onRegister={onRegisterCollection}
			/>
		</div>
	);
}
