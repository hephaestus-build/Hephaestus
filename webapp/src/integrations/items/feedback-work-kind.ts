import type { ItemRef } from "@/api/types.gen";
import { unavailableText } from "@/integrations/items/ladder";
import { isVisibleReference, refKey } from "@/lib/item-reference";
import { referenceGroups } from "./phrasing";

import { count } from "@/components/practice-vocabulary/feedback-text";

export const workKey = ({ id, reference }: ItemRef) =>
	isVisibleReference(reference) ? refKey(reference) : `unavailable:${id}`;

export function workSeenIn(refs: readonly ItemRef[]) {
	const unique = [...new Map(refs.map((ref) => [workKey(ref), ref])).values()];
	const { visible, hidden } = referenceGroups(unique, (item) => item.reference);
	const digits = visible.some(({ pieces }) => pieces.length >= 10);
	const groups = visible.map(({ noun, pieces, source, ...group }) => {
		const amount = `${count(pieces.length, noun.one, noun.many, digits)}${source ? ` on ${source}` : ""}`;
		return {
			...group,
			pieces,
			amount,
			label: `Recurring in ${amount}`,
			these: pieces.length === 1 ? `this ${noun.one}` : `these ${noun.many}`,
		};
	});
	return hidden.length > 0
		? [
				...groups,
				{
					key: "unavailable",
					label: unavailableText,
					amount: unavailableText,
					pieces: hidden,
					kind: undefined,
					provider: undefined,
					these: undefined,
				},
			]
		: groups;
}

export type WorkSeenIn = ReturnType<typeof workSeenIn>[number];
