import { Link, useMatchRoute } from "@tanstack/react-router";

import { pageIcons } from "@/components/patterns/navigation/page-icons";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuBadge,
	SidebarMenuButton,
	SidebarMenuItem,
} from "@/components/ui/sidebar";
import { currentEntry, type NavigationEntry } from "@/lib/commands/navigation-entry";
import { entryLabel, type PageId } from "@/lib/navigation-labels";

/** What waits behind an entry: a count beside its name, or a dot on its icon. */
export interface EntryMark {
	id: PageId;
	/** Follows the entry's name for a screen reader and in the tooltip, such as "new answer". */
	label: string;
	count?: number;
}

export interface NavEntriesProps {
	/** Names the list. It shows above the entries unless `labelHidden`. */
	label: string;
	labelHidden?: boolean;
	entries: readonly NavigationEntry[];
	/** All entries of the sidebar, which decide together which one is current. */
	siblings?: readonly NavigationEntry[];
	mark?: EntryMark;
}

export function NavEntries({
	label,
	labelHidden = false,
	entries,
	siblings = entries,
	mark,
}: NavEntriesProps) {
	const matchRoute = useMatchRoute();
	const current = currentEntry(
		siblings,
		({ to, params }, fuzzy) => matchRoute({ to, params, fuzzy, includeSearch: false }) !== false,
	);
	const teamPage = matchRoute({ to: "/w/$workspaceSlug/teams/$teamId" }) !== false;
	return (
		<SidebarGroup>
			{!labelHidden && <SidebarGroupLabel>{label}</SidebarGroupLabel>}
			<SidebarMenu aria-label={label}>
				{entries.map(({ id, link }) => {
					const name = entryLabel(id);
					const Icon = pageIcons[id];
					const marked = mark?.id === id ? mark : undefined;
					const fullName = marked ? `${name}, ${marked.label}` : name;
					const active = current?.id === id || (id === "teams" && teamPage);
					return (
						<SidebarMenuItem key={id}>
							<SidebarMenuButton
								tooltip={fullName}
								aria-label={marked && fullName}
								data-agent-confirm={
									id === "ask-hephaestus"
										? "Opens your conversation with Hephaestus and marks its answers read."
										: undefined
								}
								isActive={active}
								render={
									<Link
										{...link}
										// The entry stays current on each of its tabs, not only on the one it opens.
										activeOptions={{ exact: true, includeSearch: false }}
									/>
								}
							>
								{Icon && <Icon aria-hidden />}
								{marked && marked.count === undefined && (
									<span
										aria-hidden
										className="absolute start-5 top-1.5 size-2 rounded-full bg-primary ring-2 ring-sidebar"
									/>
								)}
								<span>{name}</span>
							</SidebarMenuButton>
							{marked?.count !== undefined && (
								<SidebarMenuBadge aria-hidden>
									{marked.count > 99 ? "99+" : marked.count}
								</SidebarMenuBadge>
							)}
						</SidebarMenuItem>
					);
				})}
			</SidebarMenu>
		</SidebarGroup>
	);
}
