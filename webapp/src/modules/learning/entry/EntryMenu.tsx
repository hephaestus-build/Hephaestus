import { MoreHorizontal } from "lucide-react";
import type { ReactElement, RefObject } from "react";
import type { ManagedLearningEntry } from "@/api/types.gen";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import type { CatalogMoveActions } from "./SortableCatalogTree";

export interface EntryMenuProps {
	entry: ManagedLearningEntry;
	/** A write of this entry is on its way. */
	pending: boolean;
	/** The id of the element that takes the focus when the row goes, such as after a delete. */
	removedFocusId: string;
	/** The button that opens the menu, for a question that gives the focus back to it. */
	triggerRef?: RefObject<HTMLButtonElement | null>;
	/** A link without content to the Manage page of the entry. Left out on that page. */
	editLink?: ReactElement;
	/** Left out where the entry cannot help with anything, and where the page has its own control. */
	onChooseHelpsWith?: () => void;
	/** The place of the row in a list that an admin orders. */
	move?: Omit<CatalogMoveActions, "moveTo">;
	onSetState: (entry: ManagedLearningEntry, state: "ACTIVE" | "ARCHIVED") => void;
	/** The parent asks first. */
	onDelete: (entry: ManagedLearningEntry) => void;
}

/** What an admin can do with one entry. A published entry is archived. Only a draft that nobody published is deleted. */
export function EntryMenu({
	entry,
	pending,
	removedFocusId,
	triggerRef,
	editLink,
	onChooseHelpsWith,
	move,
	onSetState,
	onDelete,
}: EntryMenuProps) {
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);
	const onlyState = editLink === undefined;
	return (
		<span ref={keepFocusOnPage} className="contents">
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							ref={triggerRef ?? move?.triggerRef}
							variant={onlyState ? "outline" : "ghost"}
							size={onlyState ? "icon" : "icon-sm"}
							aria-label={`More actions for ${entry.name}`}
						>
							<MoreHorizontal />
						</Button>
					}
				/>
				{/* Outside the row: `CatalogMoveActions` says why. */}
				<DropdownMenuContent align="end" container={document.body} finalFocus={move?.finalFocus}>
					{editLink && <DropdownMenuItem render={editLink}>Edit</DropdownMenuItem>}
					{onChooseHelpsWith && (
						<DropdownMenuItem disabled={pending} onSelect={onChooseHelpsWith}>
							Choose what it helps with
						</DropdownMenuItem>
					)}
					{move && (
						<>
							<DropdownMenuSeparator />
							<DropdownMenuGroup>
								<DropdownMenuLabel>Order</DropdownMenuLabel>
								<DropdownMenuItem disabled={!move.canMoveUp} onSelect={move.moveUp}>
									Move up
								</DropdownMenuItem>
								<DropdownMenuItem disabled={!move.canMoveDown} onSelect={move.moveDown}>
									Move down
								</DropdownMenuItem>
							</DropdownMenuGroup>
						</>
					)}
					{!onlyState && <DropdownMenuSeparator />}
					{entry.state === "ACTIVE" && (
						<DropdownMenuItem disabled={pending} onSelect={() => onSetState(entry, "ARCHIVED")}>
							Archive
						</DropdownMenuItem>
					)}
					{entry.state === "ARCHIVED" && (
						<DropdownMenuItem disabled={pending} onSelect={() => onSetState(entry, "ACTIVE")}>
							Restore
						</DropdownMenuItem>
					)}
					{entry.state === "DRAFT" && (
						<DropdownMenuItem
							variant="destructive"
							disabled={pending}
							onSelect={() => onDelete(entry)}
						>
							Delete
						</DropdownMenuItem>
					)}
				</DropdownMenuContent>
			</DropdownMenu>
		</span>
	);
}
