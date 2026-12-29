import type { ReactNode } from "react";

import type { ActivityPerson, UserInfo } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { nameOrder } from "@/lib/text";

import { PersonAvatar } from "@/components/ui/avatar";

export interface ActivityAutomationListProps {
	/** Bot accounts, and accounts a workspace admin treats as automation. */
	automation: readonly ActivityPerson[];
	personLink?: (person: UserInfo) => ReactNode;
}

/**
 * Accounts whose work is automation: never a person, never in a position, and in name order, so the
 * list compares no one. Each opens its activity like a person does.
 */
export function ActivityAutomationList({ automation, personLink }: ActivityAutomationListProps) {
	const sorted = [...automation].sort((a, b) => nameOrder.compare(a.person.name, b.person.name));
	return (
		<ItemGroup variant="outline" render={<ul />}>
			{sorted.map(({ person, counts, kind }) => (
				<Item key={person.id} render={<li />} variant="row" size="sm" className="relative">
					{personLink === undefined && (
						<ItemMedia>
							<PersonAvatar person={person} />
						</ItemMedia>
					)}
					<ItemContent className="min-w-0">
						<ItemTitle className="min-w-0">
							{personLink?.(person) ?? <InlineLink lines={1}>{person.name}</InlineLink>}
							<Badge variant="muted">{kind === "BOT" ? "Bot" : "Treated as automation"}</Badge>
						</ItemTitle>
						<ItemDescription className="text-xs tabular-nums">
							{counts.contributions} {counts.contributions === 1 ? "contribution" : "contributions"}
						</ItemDescription>
					</ItemContent>
				</Item>
			))}
		</ItemGroup>
	);
}
