import type { ItemRef } from "@/api/types.gen";
import { refKey } from "@/integrations/items/ladder";
import { workNames } from "@/lib/item-kinds";
import { isVisibleReference } from "@/lib/item-reference";

import { count } from "@/components/practice-vocabulary/feedback-text";

export const workKey = ({ id, reference }: ItemRef) =>
	isVisibleReference(reference) ? refKey(reference) : `unavailable:${id}`;

export interface WorkSeenIn {
	kind?: string;
	provider?: string;
	label: string;
	pieces: ItemRef[];
	these: string;
}

export function workSeenIn(refs: readonly ItemRef[]): WorkSeenIn | undefined {
	const pieces = [...new Map(refs.map((ref) => [workKey(ref), ref])).values()];
	if (pieces.length === 0) {
		return undefined;
	}
	const kinds = pieces.flatMap(({ reference }) =>
		isVisibleReference(reference)
			? [{ key: reference.kind, name: reference.noun, provider: reference.origin.provider }]
			: [],
	);
	const name = workNames(kinds);
	const noun =
		kinds.length !== pieces.length || name.one === "work"
			? { one: "piece of reviewed work", many: "pieces of reviewed work" }
			: name;
	return {
		kind:
			kinds.length === pieces.length && kinds.every(({ key }) => key === kinds[0]?.key)
				? kinds[0]?.key
				: undefined,
		provider:
			kinds.length === pieces.length &&
			kinds.every(({ provider }) => provider === kinds[0]?.provider)
				? kinds[0]?.provider
				: undefined,
		label: `Recurring in ${count(pieces.length, noun.one, noun.many)}`,
		pieces,
		these: pieces.length === 1 ? `this ${noun.one}` : `these ${noun.many}`,
	};
}
