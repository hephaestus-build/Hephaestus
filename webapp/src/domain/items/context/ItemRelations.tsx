import type { ItemPartsGap } from "@/api/types.gen";
import type { Visible } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import {
	missingText,
	ownName,
	RELATION_GROUPS,
	partPhrase,
	sameEnd,
	statedIn,
	type ContextRelation,
	type WordsFor,
	wordsOf,
} from "./context";
import { fieldLabel, relationWords } from "./relation-defs";

export interface ItemRelationsProps {
	/** The item whose page this is. Each row reads its relation from this end. */
	here: Visible;
	relations: readonly ContextRelation[];
	/** The tool that states a relation names it, and the tool of a part names the part. */
	wordsFor?: WordsFor;
	/** Set when the read returned less than the tool has. */
	missing?: ItemPartsGap;
}

/**
 * What a piece of work is connected to: one row for each relation, read from the work itself.
 * People have their own list. A relation between two parts of this work is not a row.
 */
export function ItemRelations({ here, relations, wordsFor, missing }: ItemRelationsProps) {
	const found = relations.flatMap((relation) => {
		const outgoing = sameEnd(relation.from, here);
		const other = outgoing ? relation.to : relation.from;
		const words = statedIn(relation, here, wordsFor);
		const named = relationWords(relation.type, other, words);
		// Exactly one end is this work.
		if (named.group === "people" || outgoing === sameEnd(relation.to, here)) {
			return [];
		}
		const stated =
			relation.origin === "TEXT"
				? `found in ${partPhrase(relation.from.part?.type ?? "text", words)}`
				: undefined;
		const inside =
			other.part !== undefined && (outgoing || stated === undefined)
				? `in ${partPhrase(other.part.type, wordsOf(other, wordsFor))}`
				: undefined;
		const unnamed = outgoing || named.to !== undefined ? undefined : ownName(relation.type);
		return [
			{
				relation,
				other,
				group: named.group,
				label: outgoing ? named.from : (named.to ?? "Linked from"),
				notes: [unnamed, inside, stated].filter((note) => note !== undefined),
			},
		];
	});
	const rows = RELATION_GROUPS.flatMap((group) => found.filter((row) => row.group === group));
	if (rows.length === 0 && missing === undefined) {
		return null;
	}
	return (
		<div className="grid gap-2 text-sm">
			{rows.length > 0 && (
				<ItemScope
					items={rows.flatMap(({ other }) =>
						isVisibleReference(other.reference) ? [other.reference] : [],
					)}
				>
					<ul aria-label="Linked work" className="@container/relations divide-y border-y">
						{rows.map(({ relation, other, label, notes }, index) => (
							<li
								key={index}
								className="grid grid-cols-1 gap-x-3 gap-y-0.5 py-2 @sm/relations:grid-cols-[8rem_minmax(0,1fr)]"
							>
								<span className="text-xs/5 text-muted-foreground">{label}</span>
								<span className="grid min-w-0 gap-0.5">
									<ItemReference to={other.reference} level="named" />
									{(notes.length > 0 || Object.keys(relation.fields).length > 0) && (
										<span className="flex flex-wrap gap-x-3 text-xs wrap-anywhere text-muted-foreground">
											{Object.entries(relation.fields).map(([name, value]) => (
												<span key={name}>
													{fieldLabel(name)}: <bdi className="text-foreground">{value}</bdi>
												</span>
											))}
											{notes.map((note) => (
												<span key={note}>{note}</span>
											))}
										</span>
									)}
								</span>
							</li>
						))}
					</ul>
				</ItemScope>
			)}
			{missing !== undefined && <p className="text-muted-foreground">{missingText(missing)}</p>}
		</div>
	);
}
