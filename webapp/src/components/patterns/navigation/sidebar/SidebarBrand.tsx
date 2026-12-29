import { Link, type LinkOptions } from "@tanstack/react-router";
import { PanelLeftIcon, SearchIcon, XIcon } from "lucide-react";
import type { Ref } from "react";

import { cn } from "cn";
import { HephaestusWordmark } from "@/components/brand/HephaestusLogo";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DrawerClose } from "@/components/ui/drawer";
import { FOCUS_RING } from "@/components/ui/focus";
import { Kbd } from "@/components/ui/kbd";
import { SidebarTrigger, useSidebar } from "@/components/ui/sidebar";
import { Tooltip, TooltipContent, TooltipShortcut, TooltipTrigger } from "@/components/ui/tooltip";
import {
	COMMAND_PALETTE_SHORTCUT,
	shortcutAria,
	shortcutLabel,
	SIDEBAR_SHORTCUT,
} from "@/lib/keyboard-shortcuts";

export interface ShellSearch {
	onOpen: () => void;
	/** The person points at or focuses the control: a moment to load the palette before the press. */
	onPrepare?: () => void;
	/** The search button of an open sidebar, where focus returns after the palette or a panel closes. */
	ref?: Ref<HTMLButtonElement>;
}

export interface SidebarBrandProps {
	/** Where the mark and the name lead. */
	home: LinkOptions;
	/** The name of a deployment that is not production, such as "Staging". */
	environmentName?: string;
	search: ShellSearch;
}

/**
 * The top row of the sidebar. The mark keeps its place when the sidebar folds: there it is the
 * button that opens the sidebar again, and turns into the sidebar icon on hover, focus and touch. Search has
 * no button there: its shortcut still opens it.
 */
export function SidebarBrand({ home, environmentName, search }: SidebarBrandProps) {
	const { isMobile, state } = useSidebar();
	const folded = state === "collapsed" && !isMobile;
	return (
		<div className="group/brand relative flex h-8 shrink-0 items-center max-md:h-11">
			{/* One picture for both states, so the mark does not load again when the sidebar folds. */}
			<HephaestusMark
				size={24}
				className={cn(
					"absolute start-1 top-1 z-10 max-md:top-2.5",
					folded &&
						"group-has-[[data-sidebar=trigger]:focus-visible]/brand:opacity-0 group-has-[[data-sidebar=trigger]:hover]/brand:opacity-0 no-hover:opacity-0",
				)}
			/>
			{!folded && (
				<Link
					{...home}
					aria-label="Hephaestus home"
					className={cn("flex h-8 shrink-0 items-center rounded-md ps-9 pe-1", FOCUS_RING)}
				>
					<HephaestusWordmark className="text-base" />
				</Link>
			)}
			{!folded && environmentName !== undefined && (
				<Badge variant="warning" className="min-w-0 shrink" title={environmentName}>
					<span className="truncate">{environmentName}</span>
				</Badge>
			)}
			<div className={cn("flex shrink-0 items-center", folded ? "absolute start-0" : "ms-auto")}>
				{!folded && <SearchButton {...search} />}
				{isMobile ? <CloseButton /> : <ToggleButton folded={folded} />}
			</div>
		</div>
	);
}

/** One button that changes its place, so a keyboard reader who folds the sidebar keeps the focus on it. */
function ToggleButton({ folded }: { folded: boolean }) {
	return (
		// The tooltip's own shortcut would announce the alternatives of this one twice.
		<Tooltip>
			<TooltipTrigger
				render={
					<SidebarTrigger
						className="group/toggle"
						aria-keyshortcuts={shortcutAria(SIDEBAR_SHORTCUT)}
					/>
				}
			>
				<PanelLeftIcon
					aria-hidden
					className={cn(
						"rtl:-scale-x-100",
						folded &&
							"opacity-0 group-hover/toggle:opacity-100 group-focus-visible/toggle:opacity-100 no-hover:opacity-100",
					)}
				/>
			</TooltipTrigger>
			<TooltipContent side={folded ? "right" : "bottom"}>
				Toggle sidebar <Kbd className="ms-2 -me-1">{shortcutLabel(SIDEBAR_SHORTCUT)}</Kbd>
			</TooltipContent>
		</Tooltip>
	);
}

function SearchButton({ onOpen, onPrepare, ref }: ShellSearch) {
	const { setOpenMobile } = useSidebar();
	return (
		<Tooltip shortcut={COMMAND_PALETTE_SHORTCUT.keys[0]}>
			<TooltipTrigger
				render={
					<Button
						ref={ref}
						variant="quiet"
						size="icon-sm"
						className="max-md:size-11"
						aria-label="Search pages and actions"
						onClick={() => {
							setOpenMobile(false);
							onOpen();
						}}
						onPointerEnter={onPrepare}
						onFocus={onPrepare}
					/>
				}
			>
				<SearchIcon aria-hidden />
			</TooltipTrigger>
			<TooltipContent side="bottom">
				Search <TooltipShortcut />
			</TooltipContent>
		</Tooltip>
	);
}

function CloseButton() {
	return (
		<DrawerClose
			render={
				<Button
					variant="quiet"
					size="icon-sm"
					className="max-md:size-11"
					aria-label="Close navigation"
				/>
			}
		>
			<XIcon aria-hidden />
		</DrawerClose>
	);
}
