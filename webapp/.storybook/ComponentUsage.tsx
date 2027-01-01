import { useState } from "react";
import { toId } from "storybook/internal/csf";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { ScrollArea } from "@/components/ui/scroll-area";
import { startCase } from "./component-name";

import type { IndexedImports } from "./shared-stories";

declare const __STORY_IMPORTS__: IndexedImports;

function References({ label, titles }: { label: string; titles: string[] }) {
	const [query, setQuery] = useState("");
	if (titles.length === 0) {
		return null;
	}
	const filter = query.trim().toLowerCase();
	const matches = titles
		.map((title) => ({
			title,
			name: startCase(title.split("/").at(-1) ?? title),
			area: startCase(title.split("/")[1] ?? ""),
		}))
		.filter(({ name, area }) => `${area} ${name}`.toLowerCase().includes(filter));
	return (
		<Collapsible>
			<CollapsibleSummary>
				{label} ({titles.length})
			</CollapsibleSummary>
			<CollapsibleContent>
				{titles.length > 12 && (
					<SearchInput
						className="my-2 max-w-sm"
						aria-label={`Search ${label.toLowerCase()} links`}
						placeholder="Filter by component or area…"
						value={query}
						onChange={(event) => setQuery(event.target.value)}
					/>
				)}
				{matches.length === 0 ? (
					<p role="status" className="py-2 text-muted-foreground">
						No matching components.
					</p>
				) : (
					<ScrollArea viewportClassName="max-h-72">
						<ul className="grid gap-x-6 gap-y-2 p-2 sm:grid-cols-2">
							{matches.map(({ title, name, area }) => (
								<li key={title} className="min-w-0 wrap-anywhere">
									<InlineLink
										target="_top"
										tone="prose"
										href={`./?path=/docs/${toId(title, "docs")}`}
									>
										{name}
									</InlineLink>
									<span className="ms-2 text-xs text-muted-foreground">{area}</span>
								</li>
							))}
						</ul>
					</ScrollArea>
				)}
			</CollapsibleContent>
		</Collapsible>
	);
}

/** Both directions refer to documented components with a direct import at Storybook startup. */
export default function ComponentUsage({ title }: { title: string }) {
	const { titles, imports } = __STORY_IMPORTS__;
	const self = titles.indexOf(title);
	const dependencies = (imports[self] ?? []).flatMap((index) => titles[index] ?? []);
	const consumers = titles.filter((_, index) => imports[index]?.includes(self) === true);
	if (dependencies.length === 0 && consumers.length === 0) {
		return null;
	}
	return (
		<nav
			aria-label="Related components"
			className="mt-4 border-t py-2 font-sans text-sm text-foreground"
		>
			<References label="Used by" titles={consumers} />
			<References label="Built with" titles={dependencies} />
		</nav>
	);
}
