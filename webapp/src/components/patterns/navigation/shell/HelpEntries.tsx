import {
	BookOpenIcon,
	KeyboardIcon,
	type LucideIcon,
	ServerCogIcon,
	SparklesIcon,
} from "lucide-react";
import type { ReactNode } from "react";

import {
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuShortcut,
} from "@/components/ui/dropdown-menu";
import { OutboundMark } from "@/components/ui/inline-link";
import { docUrl } from "@/lib/docs-url";
import {
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	shortcutLabel,
} from "@/lib/keyboard-shortcuts";
import { releaseNotesUrl } from "@/lib/source-links";

export interface HelpEntriesProps {
	/** An admin of the workspace or of the instance also gets the Admin guide. */
	isAdmin: boolean;
	/** The entry of Get started. Absent once every step is done. */
	getStarted?: ReactNode;
	onShowKeyboardShortcuts: () => void;
}

/** What a person reads to find their way, in the Help menu. */
export function HelpEntries({ isAdmin, getStarted, onShowKeyboardShortcuts }: HelpEntriesProps) {
	return (
		<DropdownMenuGroup>
			{getStarted}
			<OutboundItem icon={BookOpenIcon} href={docUrl("userGuide")}>
				User guide
			</OutboundItem>
			{isAdmin && (
				<OutboundItem icon={ServerCogIcon} href={docUrl("adminGuide")}>
					Admin guide
				</OutboundItem>
			)}
			<DropdownMenuItem onSelect={onShowKeyboardShortcuts}>
				<KeyboardIcon aria-hidden />
				<span>Keyboard shortcuts</span>
				<Keys shortcut={SHORTCUTS_SHEET_SHORTCUT} />
			</DropdownMenuItem>
			<OutboundItem icon={SparklesIcon} href={releaseNotesUrl()}>
				What’s new
			</OutboundItem>
		</DropdownMenuGroup>
	);
}

function OutboundItem({
	icon: Icon,
	href,
	children,
}: {
	icon: LucideIcon;
	href: string;
	children: string;
}) {
	return (
		<DropdownMenuItem render={<a href={href} target="_blank" rel="noopener noreferrer" />}>
			<Icon aria-hidden />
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
