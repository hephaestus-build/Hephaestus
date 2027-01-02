import { Link } from "@tanstack/react-router";

import {
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	shortcutLabel,
} from "@/app/shell/keyboard-shortcuts";
import {
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuShortcut,
} from "@/components/ui/dropdown-menu";
import { OutboundMark } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { docUrl } from "@/lib/docs-url";
import { type RunningBuild, shortVersion } from "@/lib/running-build";
import { BUG_REPORT_URL, IDEAS_URL, releaseNotesUrl } from "@/lib/source-links";

export interface HelpEntriesProps {
	/** An admin of the workspace or of the instance also gets the Admin guide. */
	isAdmin: boolean;
	/** What runs on this server. */
	build: RunningBuild;
	onShowKeyboardShortcuts: () => void;
}

/**
 * What a person reads to find their way, or about this server, in the Help menu. Only the main menu has
 * icons, so its entries stand out.
 */
export function HelpEntries({ isAdmin, build, onShowKeyboardShortcuts }: HelpEntriesProps) {
	return (
		<>
			<DropdownMenuGroup>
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
				<DropdownMenuLabel className="whitespace-normal">
					What you post on GitHub is public.
				</DropdownMenuLabel>
				<OutboundItem href={BUG_REPORT_URL}>Report a bug</OutboundItem>
				<OutboundItem href={IDEAS_URL}>Suggest an idea</OutboundItem>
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
function Keys({ shortcut }: { shortcut: KeyboardShortcut }) {
	return (
		<DropdownMenuShortcut className="pointer-coarse:hidden">
			{shortcutLabel(shortcut)}
		</DropdownMenuShortcut>
	);
}
