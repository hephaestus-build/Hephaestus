import { LockKeyholeIcon } from "lucide-react";
import type { ItemPartsGap } from "@/api/types.gen";
import type { Visible } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { NOTICE_TRAITS } from "@/domain/items/ladder";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import {
	missingText,
	ownName,
	sameEnd,
	statedIn,
	type ContextEnd,
	type ContextRelation,
	type WordsFor,
} from "./context";
import { fieldLabel, relationWords } from "./relation-defs";

export interface ItemPeopleProps {
	/** The item whose page this is. */
	here: Visible;
	/** The relations of the item. Only those of the group "people" are listed. */
	relations: readonly ContextRelation[];
	/** The tool that states a relation names the role. */
	wordsFor?: WordsFor;
	/** Set when the read returned less than the tool has. */
	missing?: ItemPartsGap;
}

/**
 * Who takes part in a piece of work, under the role that the tool gives each of them.
 * A team is one entry: the tool asks its members, and the list does not name them.
 */
export function ItemPeople({ here, relations, wordsFor, missing }: ItemPeopleProps) {
	const roles = new Map<
		string,
		{ relation: ContextRelation; other: ContextEnd; note?: string }[]
	>();
	for (const relation of relations) {
		const outgoing = sameEnd(relation.from, here);
		const other = outgoing ? relation.to : relation.from;
		const named = relationWords(relation.type, other, statedIn(relation, here, wordsFor));
		if (named.group !== "people" || outgoing === sameEnd(relation.to, here)) {
			continue;
		}
		// Nobody knows the role of a type without words from its other end. The type keeps its name as a note.
		const unnamed = !outgoing && named.to === undefined;
		const role = outgoing ? named.from : (named.to ?? "Connected");
		const entry = { relation, other, note: unnamed ? ownName(relation.type) : undefined };
		roles.set(role, [...(roles.get(role) ?? []), entry]);
	}
	if (roles.size === 0 && missing === undefined) {
		return null;
	}
	return (
		<div className="grid gap-2 text-sm">
			{roles.size > 0 && (
				<ItemScope
					items={[...roles.values()].flatMap((entries) =>
						entries.flatMap(({ other }) =>
							isVisibleReference(other.reference) ? [other.reference] : [],
						),
					)}
				>
					<div className="@container/people">
						<dl
							aria-label="People"
							className="grid grid-cols-1 gap-x-3 gap-y-2 @sm/people:grid-cols-[8rem_minmax(0,1fr)]"
						>
							{Array.from(roles, ([role, entries]) => (
								<div key={role} className="col-span-full grid grid-cols-subgrid gap-y-0.5">
									<dt className="text-xs/5 text-muted-foreground">{role}</dt>
									{entries.map(({ relation, other, note }, index) => (
										<dd
											key={index}
											className="col-start-1 flex min-w-0 flex-wrap items-baseline gap-x-3 wrap-anywhere @sm/people:col-start-2"
										>
											{isVisibleReference(other.reference) ? (
												<>
													<ItemReference to={other.reference} level="named" />
													{other.reference.traits
														?.filter(({ code }) => !NOTICE_TRAITS.includes(code))
														.map(({ code, name }) => (
															<span key={code} className="text-xs text-muted-foreground">
																{name}
															</span>
														))}
												</>
											) : (
												<span className="text-muted-foreground">
													<LockKeyholeIcon
														aria-hidden
														className="me-1 inline size-3.5 align-text-bottom"
													/>
													Not available
												</span>
											)}
											{Object.entries(relation.fields).map(([name, value]) => (
												<span key={name} className="text-xs text-muted-foreground">
													{fieldLabel(name)}: <bdi className="text-foreground">{value}</bdi>
												</span>
											))}
											{note !== undefined && (
												<span className="text-xs text-muted-foreground">{note}</span>
											)}
										</dd>
									))}
								</div>
							))}
						</dl>
					</div>
				</ItemScope>
			)}
			{missing !== undefined && <p className="text-muted-foreground">{missingText(missing)}</p>}
		</div>
	);
}
