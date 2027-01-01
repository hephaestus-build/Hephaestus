import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isVisibleReference, type Visible } from "@/domain/items/item-reference";
import {
	missingText,
	RELATION_GROUPS,
	partName,
	sameEnd,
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
	missing?: string;
}

function article(noun: string) {
	return `${/^[aeiou]/iu.test(noun) ? "an" : "a"} ${noun}`;
}

/**
 * What a piece of work is connected to: one row for each relation, read from the work itself.
 * People have their own list, and a relation between two parts of this work is drawn by its thread.
 */
export function ItemRelations({ here, relations, wordsFor, missing }: ItemRelationsProps) {
	const found = relations.flatMap((relation) => {
		const outgoing = sameEnd(relation.from, here);
		const other = outgoing ? relation.to : relation.from;
		const words = wordsOf(relation.from, wordsFor);
		const named = relationWords(relation.type, words);
		if (named.group === "people" || sameEnd(other, here)) {
			return [];
		}
		const writtenIn = relation.from.part?.type ?? "text";
		const stated =
			relation.origin === "TEXT"
				? `found in ${writtenIn === "text" ? "the text" : article(partName(writtenIn, words))}`
				: undefined;
		const inside =
			other.part !== undefined && (outgoing || stated === undefined)
				? partName(other.part.type, wordsOf(other, wordsFor))
				: undefined;
		return [
			{
				relation,
				words,
				other,
				group: named.group,
				label: outgoing ? named.from : named.to,
				notes: [inside, stated].filter((note) => note !== undefined),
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
						{rows.map(({ relation, words, other, label, notes }, index) => (
							<li
								key={index}
								className="grid grid-cols-1 gap-x-3 gap-y-0.5 py-2 @sm/relations:grid-cols-[8rem_minmax(0,1fr)]"
							>
								<span className="text-xs/5 text-muted-foreground">{label}</span>
								<span className="grid min-w-0 gap-0.5">
									<ItemReference to={other.reference} level="named" />
									{(notes.length > 0 || Object.keys(relation.fields).length > 0) && (
										<span className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
											{Object.entries(relation.fields).map(([name, value]) => (
												<span key={name}>
													{fieldLabel(name, words)}: <bdi className="text-foreground">{value}</bdi>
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
