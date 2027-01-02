import { MoreHorizontal } from "lucide-react";
import type { ReactElement } from "react";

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

import type { EntryMenuProps } from "@/modules/learning/entry/EntryMenu";

export interface CatalogEntryMenuProps {
	name: string;
	/** Workspaces can take it. */
	offered: boolean;
	/** A write of this entry is on its way. */
	pending: boolean;
	/** The page holds changes that are not saved. Every other write would leave them behind. */
	unsaved?: boolean;
	/** A link without content to the page of the entry. Left out on that page. */
	editLink?: ReactElement;
	/** The place of a competency in the order. */
	move?: EntryMenuProps["move"];
	/** Runs at once. The host offers Undo. */
	onSetOffered: (offered: boolean) => void;
	/** What ends the text that was written here. The parent asks first. */
	end?: { label: string; onSelect: () => void };
}

/** What an instance admin can do with one entry of the catalog beside its text. */
export function CatalogEntryMenu({
	name,
	offered,
	pending,
	unsaved = false,
	editLink,
	move,
	onSetOffered,
	end,
}: CatalogEntryMenuProps) {
	const inList = editLink !== undefined;
	const disabled = pending || unsaved;
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button
						ref={move?.triggerRef}
						variant={inList ? "ghost" : "outline"}
						size={inList ? "icon-sm" : "icon"}
						aria-label={`More actions for ${name}`}
					>
						<MoreHorizontal />
					</Button>
				}
			/>
			{/* Outside the row: `CatalogMoveActions` says why. */}
			<DropdownMenuContent align="end" container={document.body} finalFocus={move?.finalFocus}>
				{editLink && <DropdownMenuItem render={editLink}>Edit</DropdownMenuItem>}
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
				{inList && <DropdownMenuSeparator />}
				<DropdownMenuGroup>
					{unsaved && <DropdownMenuLabel>Save your changes first</DropdownMenuLabel>}
					<DropdownMenuItem disabled={disabled} onSelect={() => onSetOffered(!offered)}>
						{offered ? "Exclude from workspaces" : "Include for workspaces"}
					</DropdownMenuItem>
					{end && (
						<DropdownMenuItem variant="destructive" disabled={disabled} onSelect={end.onSelect}>
							{end.label}
						</DropdownMenuItem>
					)}
				</DropdownMenuGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}
