import type { LinkOptions } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";

import { SearchInput } from "@/components/ui/input-group";
import { SidebarGroup, SidebarGroupLabel, SidebarMenu } from "@/components/ui/sidebar";

import { type EntryMark, NavItem } from "./NavEntries";

export interface AreaEntry {
	id: string;
	label: string;
	icon: ReactNode;
	link: LinkOptions;
	current: boolean;
	mark?: Pick<EntryMark, "label" | "count">;
	/** Other words that the filter finds the entry by. */
	keywords?: readonly string[];
}

export interface AreaNavigationProps {
	/** Names the filter, such as "Filter instance administration". */
	filterLabel: string;
	groups: readonly { label: string; entries: readonly AreaEntry[] }[];
}

/** With fewer entries, all of them are in view, and a filter is one more thing to read. */
const ENTRIES_FOR_A_FILTER = 9;

/** The second sidebar: the entries of instance administration, in groups. */
export function AreaNavigation({ filterLabel, groups }: AreaNavigationProps) {
	const [query, setQuery] = useState("");
	const words = query.toLowerCase().split(/\s+/u).filter(Boolean);
	const filtered = groups
		.map((group) => ({
			...group,
			entries: group.entries.filter(({ label, keywords = [] }) => {
				const text = [group.label, label, ...keywords].join(" ").toLowerCase();
				return words.every((word) => text.includes(word));
			}),
		}))
		.filter(({ entries }) => entries.length > 0);
	const count = groups.reduce((sum, { entries }) => sum + entries.length, 0);
	return (
		<>
			{count >= ENTRIES_FOR_A_FILTER && (
				// Folded, it keeps its place and nobody can reach it, so the icons below do not move.
				<SidebarGroup className="group-data-[collapsible=icon]:invisible">
					<SearchInput
						variant="quiet"
						aria-label={filterLabel}
						placeholder="Filter"
						value={query}
						onChange={(event) => setQuery(event.target.value)}
					/>
				</SidebarGroup>
			)}
			{filtered.map(({ label, entries }) => (
				<SidebarGroup key={label}>
					<SidebarGroupLabel>{label}</SidebarGroupLabel>
					<SidebarMenu aria-label={label}>
						{entries.map(({ id, current, ...entry }) => (
							<NavItem key={id} active={current} {...entry} />
						))}
					</SidebarMenu>
				</SidebarGroup>
			))}
			<p role="status" className="px-4 text-sm text-muted-foreground empty:hidden">
				{filtered.length === 0 && count > 0 ? `Nothing matches “${query.trim()}”.` : null}
			</p>
		</>
	);
}
