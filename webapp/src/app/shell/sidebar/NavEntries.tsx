import { Link, type LinkOptions, useMatchRoute } from "@tanstack/react-router";
import { cn } from "cn";
import type { ReactNode } from "react";

import { pageIcons } from "@/app/shell/page-icons";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuBadge,
	SidebarMenuButton,
	SidebarMenuItem,
} from "@/components/ui/sidebar";
import {
	currentEntry,
	entryConfirm,
	type NavigationEntry,
} from "@/domain/navigation/navigation-entry";
import { entryLabel, type PageId } from "@/domain/navigation/navigation-labels";

/** What waits behind an entry: a count beside its name, or a dot on its icon. */
export interface EntryMark {
	/** The page that something waits on. The entry that holds the page shows the mark. */
	id: PageId;
	/** Follows the entry's name for a screen reader and in the tooltip, such as "new answer". */
	label: string;
	count?: number;
}

export interface NavEntriesProps {
	/** Names the list for a screen reader, and above the entries where they need a heading. */
	label: string;
	showLabel?: boolean;
	entries: readonly NavigationEntry[];
	/** All entries of the sidebar, which decide together which one is current. */
	siblings?: readonly NavigationEntry[];
	mark?: EntryMark;
}

export function NavEntries({
	label,
	showLabel = false,
	entries,
	siblings = entries,
	mark,
}: NavEntriesProps) {
	const matchRoute = useMatchRoute();
	const current = currentEntry(
		siblings,
		({ to, params }, fuzzy) => matchRoute({ to, params, fuzzy, includeSearch: false }) !== false,
	);
	return (
		<SidebarGroup>
			{showLabel && <SidebarGroupLabel>{label}</SidebarGroupLabel>}
			<SidebarMenu aria-label={label}>
				{entries.map((entry) => {
					const { id, link } = entry;
					const Icon = pageIcons[id];
					return (
						<NavItem
							key={id}
							label={entryLabel(id)}
							icon={Icon && <Icon aria-hidden />}
							link={link}
							active={current?.id === id}
							mark={
								mark !== undefined && entry.pages.some((page) => page.id === mark.id)
									? mark
									: undefined
							}
							agentConfirm={entryConfirm(entry)}
						/>
					);
				})}
			</SidebarMenu>
		</SidebarGroup>
	);
}

interface NavItemProps {
	label: string;
	icon: ReactNode;
	link: LinkOptions;
	active: boolean;
	mark?: Pick<EntryMark, "label" | "count">;
	/** What a browser assistant asks the person before it follows the link. */
	agentConfirm?: string;
}

function NavItem({ label, icon, link, active, mark, agentConfirm }: NavItemProps) {
	const fullName = mark ? `${label}, ${mark.label}` : label;
	return (
		<SidebarMenuItem>
			<SidebarMenuButton
				tooltip={fullName}
				aria-label={mark && fullName}
				data-agent-confirm={agentConfirm}
				isActive={active}
				render={
					<Link
						{...link}
						// The entry stays current on each of its tabs, not only on the one it opens.
						activeOptions={{ exact: true, includeSearch: false, includeHash: true }}
					/>
				}
			>
				{icon}
				{mark && (
					<span
						aria-hidden
						className={cn(
							"absolute start-5 top-1/2 -mt-2.5 size-2 rounded-full bg-primary ring-2 ring-sidebar",
							// An open sidebar has room for the number.
							mark.count !== undefined && "hidden group-data-[collapsible=icon]:block",
						)}
					/>
				)}
				<span>{label}</span>
			</SidebarMenuButton>
			{mark?.count !== undefined && (
				<SidebarMenuBadge aria-hidden>{mark.count > 99 ? "99+" : mark.count}</SidebarMenuBadge>
			)}
		</SidebarMenuItem>
	);
}
