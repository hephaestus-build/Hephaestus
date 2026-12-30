import type { ActivityPerson } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup, Item, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { isAvailableReference } from "@/lib/item-reference";
import { nameOrder } from "@/lib/text";

import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { count } from "@/integrations/items/phrasing";
import { ambiguousKeys } from "./activity-options";
import { activityPersonName } from "./activity-people-rows";
import { personLevel } from "./activity-search";

export interface ActivityAutomationListProps {
	/** Bot accounts, and accounts a workspace admin treats as automation. */
	automation: readonly ActivityPerson[];
	people?: readonly ActivityPerson[];
}

/**
 * Accounts whose work is automation: never a person, never in a position, and in name order, so the
 * list compares no one. Each opens its activity like a person does.
 */
export function ActivityAutomationList({ automation, people }: ActivityAutomationListProps) {
	const sorted = [...automation].sort((a, b) =>
		nameOrder.compare(activityPersonName(a.person), activityPersonName(b.person)),
	);
	const accounts = [...(people ?? []), ...automation].map(({ person }) => person);
	const repeated = ambiguousKeys(accounts.map(({ login }) => login));
	return (
		<ItemScope items={accounts.map(({ reference }) => reference)}>
			<ItemGroup variant="outline" render={<ul />}>
				{sorted.map(({ person, counts, kind }) => (
					<Item key={person.id} render={<li />} variant="row" size="sm" className="relative">
						<ItemContent className="min-w-0">
							<ItemTitle className="min-w-0">
								{repeated.has(person.login) || !isAvailableReference(person.reference) ? (
									<ItemReference to={person.reference} level="named" />
								) : (
									<InlineLink
										render={<DetailStackLink entry={personLevel(person.login)} />}
										aria-label={activityPersonName(person)}
										className="after:absolute after:inset-0"
									>
										<ItemReference to={person.reference} level="named" interactive={false} />
									</InlineLink>
								)}
								<Badge variant="muted">{kind === "BOT" ? "Bot" : "Treated as automation"}</Badge>
							</ItemTitle>
							<ItemDescription className="text-xs tabular-nums">
								{count(counts.contributions, { one: "contribution", many: "contributions" })}
							</ItemDescription>
						</ItemContent>
					</Item>
				))}
			</ItemGroup>
		</ItemScope>
	);
}
