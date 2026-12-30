import {
	CheckIcon,
	MoreHorizontalIcon,
	PauseIcon,
	PlayIcon,
	Trash2Icon,
	TriangleAlertIcon,
} from "lucide-react";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { isVisibleReference } from "@/lib/item-reference";

import type { ReactNode } from "react";
import type { OutlineCollection } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
	Popover,
	PopoverContent,
	PopoverDescription,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import { Spinner } from "@/components/ui/spinner";
import { TableCell, TableRow } from "@/components/ui/table";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { hasText } from "@/lib/text";

export interface OutlineCollectionRowProps {
	collection: OutlineCollection;
	/** Pause an ENABLED collection (reversible, no confirm — documents are kept). */
	onPause: (collection: OutlineCollection) => void;
	/** Resume a PAUSED collection (reversible, no confirm). */
	onResume: (collection: OutlineCollection) => void;
	/** Open the remove & erase confirmation dialog. */
	onRemove: (collection: OutlineCollection) => void;
	/** Mount the confirmation in the action cell so its backdrop belongs to a valid table row. */
	removalDialog?: ReactNode;
}

/**
 * One mirrored Outline collection: name with its Outline color/icon, mirror-state badge, the last
 * pass's outcome, and a state-gated row action menu. Pure — every transition is delegated upward.
 *
 * <p>This is the management plane only. Document count and freshness live in the shared
 * `WorkspaceSyncResourcesTable` the Outline page mounts above this card — the same table SCM and Slack mount,
 * so all four integrations report freshness in one language, tinted against the connection's cadence.
 * Printing them here too, from a separately-polled `collections.list`, would let the same fact disagree
 * with itself on screen and could not tint a reading stale against that cadence.
 *
 * <p>The sync error and the budget-skip detail hang off a {@link Popover}, not a tooltip: a tooltip
 * never opens on touch, and the sync error is the one string an admin has to be able to read, select
 * and copy. Both are properties of the last pass rather than of a count, so both sit in the Sync cell.
 */
export function OutlineCollectionRow({
	collection,
	onPause,
	onResume,
	onRemove,
	removalDialog,
}: OutlineCollectionRowProps) {
	const label = refText(collection.reference);
	const deleted = collection.state === "DELETED";

	return (
		<TableRow>
			<TableCell>
				<div className="flex items-center gap-2">
					{isVisibleReference(collection.reference) && (
						<OutlineCollectionIcon icon={collection.icon} color={collection.color} name={label} />
					)}
					<ItemReference to={collection.reference} level="named" textOnly />
				</div>
				{/* Only the human-facing Outline urlId is worth a subtitle — the raw UUID is noise. */}
				{isVisibleReference(collection.reference) && hasText(collection.urlId) && (
					<div className="font-mono text-xs text-muted-foreground">{collection.urlId}</div>
				)}
			</TableCell>

			<TableCell>
				{/* Word + icon for every state (never color-only) so the status survives WCAG 1.4.1. */}
				<MirrorStateBadge state={collection.state} />
			</TableCell>

			<TableCell>
				{deleted ? (
					<span className="text-muted-foreground">No longer synced</span>
				) : (
					<div className="flex items-center gap-2">
						{collection.syncStatus === "PENDING" ? (
							<Badge variant="secondary">
								{/* The visible "Syncing…" text carries the meaning; hide the spinner from AT so the
								row doesn't double-announce a generic "Loading" live region per collection. */}
								<Spinner className="size-3" role="presentation" aria-hidden />
								Syncing…
							</Badge>
						) : (
							<Badge variant="outline">
								<CheckIcon className="size-3 text-muted-foreground" aria-hidden />
								Up to date
							</Badge>
						)}
						{hasText(collection.lastSyncError) && (
							<Popover>
								<PopoverTrigger
									render={
										<Button
											variant="ghost"
											size="icon-xs"
											className="text-destructive"
											aria-label={`Sync error for ${label}`}
										>
											<TriangleAlertIcon aria-hidden />
										</Button>
									}
								/>
								<PopoverContent align="start" className="max-w-sm">
									<PopoverTitle>Last sync failed</PopoverTitle>
									<PopoverDescription className="break-words whitespace-pre-wrap select-text">
										{collection.lastSyncError}
									</PopoverDescription>
								</PopoverContent>
							</Popover>
						)}
						{collection.exportsSkippedForBudget !== null &&
							collection.exportsSkippedForBudget > 0 && (
								<Popover>
									{/* A property of the last pass, so it sits with the pass's other outcome (the sync
								error) rather than beside a count. Warning, not destructive — this is expected budget
								throttling, and the next reconcile catches these up. */}
									<PopoverTrigger
										render={
											<Button
												variant="ghost"
												size="icon-xs"
												className="text-warning"
												aria-label={`${collection.exportsSkippedForBudget} ${collection.exportsSkippedForBudget === 1 ? "document" : "documents"} skipped in ${label}`}
											>
												<TriangleAlertIcon aria-hidden />
											</Button>
										}
									/>
									<PopoverContent align="start" className="max-w-sm">
										<PopoverTitle>Some documents were skipped</PopoverTitle>
										<PopoverDescription className="break-words">
											The last sync skipped {collection.exportsSkippedForBudget}{" "}
											{collection.exportsSkippedForBudget === 1 ? "document" : "documents"} because
											the shared request budget ran out. The next sync picks up anything skipped.
										</PopoverDescription>
									</PopoverContent>
								</Popover>
							)}
					</div>
				)}
			</TableCell>

			<TableCell className="text-right">
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<Button variant="ghost" size="icon-sm" aria-label={`Actions for ${label}`}>
								<MoreHorizontalIcon className="size-4" />
							</Button>
						}
					/>
					<DropdownMenuContent align="end">
						{collection.state === "PAUSED" && (
							<DropdownMenuItem onSelect={() => onResume(collection)}>
								<PlayIcon className="size-4" />
								Resume
							</DropdownMenuItem>
						)}
						{collection.state === "ENABLED" && (
							<DropdownMenuItem onSelect={() => onPause(collection)}>
								<PauseIcon className="size-4" />
								Pause
							</DropdownMenuItem>
						)}
						{!deleted && <DropdownMenuSeparator />}
						<DropdownMenuItem variant="destructive" onSelect={() => onRemove(collection)}>
							<Trash2Icon className="size-4" />
							Remove and erase…
						</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
				{removalDialog}
			</TableCell>
		</TableRow>
	);
}

function MirrorStateBadge({ state }: { state: OutlineCollection["state"] }) {
	switch (state) {
		case "ENABLED": {
			return (
				<Badge variant="success">
					<CheckIcon className="size-3" aria-hidden />
					Mirroring
				</Badge>
			);
		}
		case "PAUSED": {
			return (
				<Badge variant="outline">
					<PauseIcon className="size-3 text-muted-foreground" aria-hidden />
					Paused
				</Badge>
			);
		}
		case "DELETED": {
			return (
				<Badge variant="outline">
					<Trash2Icon className="size-3 text-muted-foreground" aria-hidden />
					Deleted in Outline
				</Badge>
			);
		}
	}
}
