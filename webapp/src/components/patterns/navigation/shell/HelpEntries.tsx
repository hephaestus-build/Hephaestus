import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import {
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuShortcut,
} from "@/components/ui/dropdown-menu";
import { OutboundMark } from "@/components/ui/inline-link";
import { docUrl } from "@/lib/docs-url";
import {
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	shortcutLabel,
} from "@/lib/keyboard-shortcuts";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { type RunningBuild, shortVersion } from "@/lib/running-build";
import { releaseNotesUrl } from "@/lib/source-links";

export interface HelpEntriesProps {
	/** An admin of the workspace or of the instance also gets the Admin guide. */
	isAdmin: boolean;
	/** The entry of Get started. Absent once every step is done. */
	getStarted?: ReactNode;
	/** What runs on this server. */
	build: RunningBuild;
	onShowKeyboardShortcuts: () => void;
}

/**
 * What a person reads to find their way, or about this server, in the Help menu. Only the main menu has
 * icons, so its entries stand out.
 */
export function HelpEntries({
	isAdmin,
	getStarted,
	build,
	onShowKeyboardShortcuts,
}: HelpEntriesProps) {
	return (
		<>
			<DropdownMenuGroup>
				{getStarted}
				<OutboundItem href={docUrl("userGuide")}>User guide</OutboundItem>
				{isAdmin && <OutboundItem href={docUrl("adminGuide")}>Admin guide</OutboundItem>}
				<DropdownMenuItem onSelect={onShowKeyboardShortcuts}>
					<span>Keyboard shortcuts</span>
					<Keys shortcut={SHORTCUTS_SHEET_SHORTCUT} />
				</DropdownMenuItem>
				<OutboundItem href={releaseNotesUrl()}>What’s new</OutboundItem>
			</DropdownMenuGroup>
			<DropdownMenuSeparator />
			<DropdownMenuGroup>
				<DropdownMenuItem render={<Link to="/privacy" />}>{PAGE_LABELS.privacy}</DropdownMenuItem>
				<DropdownMenuItem render={<Link to="/imprint" />}>{PAGE_LABELS.imprint}</DropdownMenuItem>
				<DropdownMenuItem render={<Link to="/accessibility" />}>
					{PAGE_LABELS.accessibility}
				</DropdownMenuItem>
				<DropdownMenuItem render={<Link to="/about" />}>
					<span>About Hephaestus</span>
					<span className="ms-auto text-xs text-muted-foreground tabular-nums">
						{shortVersion(build)}
					</span>
				</DropdownMenuItem>
			</DropdownMenuGroup>
		</>
	);
}

function OutboundItem({ href, children }: { href: string; children: string }) {
	return (
		<DropdownMenuItem render={<a href={href} target="_blank" rel="noopener noreferrer" />}>
			<span>{children}</span>
			<span className="ms-auto text-muted-foreground">
				<OutboundMark />
			</span>
		</DropdownMenuItem>
	);
}

/** The keys of an entry, for a person who has a keyboard. */
export function Keys({ shortcut }: { shortcut: KeyboardShortcut }) {
	return (
		<DropdownMenuShortcut className="pointer-coarse:hidden">
			{shortcutLabel(shortcut)}
		</DropdownMenuShortcut>
	);
}
