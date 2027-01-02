import type { ReactElement, ReactNode } from "react";
import type { LearningRef, LinkedLearningEntry } from "@/api/types.gen";

import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";

import { minutesText, typeIcon, typeName } from "./entry-words";

export type EntryLink = (entry: LearningRef) => ReactElement;

export interface EntryRowsProps {
	/** Names the list. */
	label: string;
	entries: readonly LinkedLearningEntry[];
	/** A link without content to the page of an entry. */
	entryLink: EntryLink;
	/** Leave out the icon and the type where each row has the same one and the heading names it. */
	showType?: boolean;
	/** What the reader needs to know about a row, such as "In focus". */
	note?: (entry: LearningRef) => ReactNode;
}

/** Entries as rows. The whole row opens the page of its entry. */
export function EntryRows({ label, entries, entryLink, showType = false, note }: EntryRowsProps) {
	return (
		<ItemGroup variant="outline" render={<ul aria-label={label} />}>
			{entries.map((entry) => {
				const { summary, minutes, source } = entry;
				const Icon = typeIcon(entry.type);
				const facts = [
					showType && typeName(entry.type),
					minutes !== null && minutesText(minutes),
					source === "WEB" && "On the web",
				].filter((fact) => typeof fact === "string");
				const noted = note?.(entry);
				return (
					<li key={entry.key}>
						<Item render={entryLink(entry)} variant="row">
							{showType && (
								<ItemMedia variant="icon">
									<Icon aria-hidden />
								</ItemMedia>
							)}
							<ItemContent measure="sentence">
								<ItemTitle>{entry.name}</ItemTitle>
								{summary !== "" && <ItemDescription>{summary}</ItemDescription>}
							</ItemContent>
							{(facts.length > 0 || (noted !== undefined && noted !== null)) && (
								<ItemActions>
									{facts.length > 0 && (
										<span className="text-xs text-muted-foreground">{facts.join(" · ")}</span>
									)}
									{noted}
								</ItemActions>
							)}
						</Item>
					</li>
				);
			})}
		</ItemGroup>
	);
}
