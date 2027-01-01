import type { ItemEventOption } from "@/api/types.gen";
import { workKindFilterLabel, itemKindRank } from "@/domain/items/item-kinds";
import type { WorkOption } from "@/domain/items/work-options";

const ITEM_KIND_HINTS: Record<string, string> = {
	change: "Reviews a proposed code change",
	review: "Reviews one review that someone submitted on a code change",
	issue: "Reviews work described or discussed in an issue",
	conversation: "Reviews messages in a conversation thread",
	document: "Reviews the writing in a published document",
};

/** Undefined for a kind this build has never heard of, which is still offered under its own name. */
export function itemKindHint(kind: string): string | undefined {
	return ITEM_KIND_HINTS[kind];
}

export interface CatalogWorkType {
	kind: string;
	events?: readonly ItemEventOption[];
}

/** Include a saved filter even when the last practice of that kind has gone. */
export function practiceKindFilters(
	practices: readonly { kind: string }[],
	selected: string,
	options: readonly WorkOption[],
	itemTypes: readonly CatalogWorkType[] = [],
) {
	const kinds = new Set([...itemTypes, ...practices].map(({ kind }) => kind));
	if (selected !== "ALL") {
		kinds.add(selected);
	}
	return [
		{ value: "ALL", label: "All work", shortLabel: "All", srSuffix: "work" },
		...[...kinds]
			.sort((a, b) => itemKindRank(a) - itemKindRank(b))
			.map((kind) => ({
				value: kind,
				label: workKindFilterLabel(kind, options),
				events: itemTypes.find((type) => type.kind === kind)?.events,
			})),
	];
}

export function generateSlug(name: string): string {
	return name
		.toLowerCase()
		.trim()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replaceAll(/^-+|-+$/gu, "")
		.slice(0, 64);
}

export function isValidSlug(slug: string): boolean {
	return /^[a-z0-9]+(?:-[a-z0-9]+)*$/u.test(slug) && slug.length >= 3 && slug.length <= 64;
}
