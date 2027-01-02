import { FilePenLine, FilePlus2, Inbox, PackageCheck, PackageX } from "lucide-react";
import type {
	CatalogContent,
	LearningCatalogEntry,
	LearningCatalogItem,
	LearningCatalogState,
	LearningRef,
	LearningType,
	ShownText,
} from "@/api/types.gen";

import type { StatusDefs } from "@/components/patterns/status/status-def";
import { humanizeToken } from "@/lib/humanize";

import type { ChangedFact } from "@/modules/learning/entry/text-facts";
import { firstText } from "@/modules/learning/entry/what-helps";

/** An entry as its page shows it. Without a `tag` the catalog does not have it yet. */
export type ShownCatalogEntry = Pick<
	LearningCatalogEntry,
	"key" | "type" | "content" | "released" | "state" | "offered"
> & { tag: string | null };

/** Where the text of an entry comes from. Most come from Hephaestus unchanged, and those show no badge. */
export const CATALOG_STATE_DEFS: StatusDefs<LearningCatalogState> = {
	RELEASED: {
		label: "From Hephaestus",
		icon: PackageCheck,
		badgeVariant: "outline",
		description: "The text of this release of Hephaestus. A later release can bring another one.",
	},
	CHANGED_HERE: {
		label: "Changed here",
		icon: FilePenLine,
		badgeVariant: "outline",
		description: "An instance admin wrote this text over the one from Hephaestus.",
	},
	RELEASE_WAITING: {
		label: "New text to compare",
		icon: Inbox,
		badgeVariant: "warning",
		description: "It was changed here, and Hephaestus now brings another text.",
	},
	OWN: {
		label: "Written here",
		icon: FilePlus2,
		badgeVariant: "secondary",
		description: "An instance admin added it. Hephaestus has no text for it.",
	},
	NO_LONGER_RELEASED: {
		label: "No longer from Hephaestus",
		icon: PackageX,
		badgeVariant: "warning",
		description: "It was changed here, and Hephaestus no longer brings it.",
	},
};

/** The catalog has no drafts and no archive, so each entry counts as in use where a list asks. */
export const catalogRef = ({
	key,
	kind,
	type,
	name,
}: Pick<LearningCatalogItem, "key" | "kind" | "type" | "name">): LearningRef => ({
	key,
	kind,
	type,
	name,
	state: "ACTIVE",
});

/** An entry that an admin starts. The catalog has it after the first save. */
export const newCatalogEntry = (
	key: string,
	type: LearningType,
	name: string,
): ShownCatalogEntry => ({
	key,
	type,
	content: { text: firstText(type, name), icon: null, color: null, helpedBy: [] },
	released: null,
	state: "OWN",
	offered: true,
	tag: null,
});

/** The same drawing is the same picture, so the drawing itself stands for its digest. No catalog text has a place. */
export const shownText = ({ text }: CatalogContent): ShownText => ({
	...text,
	placeHidden: false,
	pictures: text.pictures.map((picture) => ({ ...picture, digest: picture.svg })),
});

/** What two contents say differently outside their texts: what helps, and the mark of a competency. */
export function changedBeside(
	ours: CatalogContent,
	offered: CatalogContent,
	nameOf: (key: string) => string,
): ChangedFact[] {
	const facts = ({ helpedBy, icon, color }: CatalogContent) => [
		{ label: "What helps", value: helpedBy.length === 0 ? null : helpedBy.map(nameOf).join("\n") },
		{ label: "Icon", value: icon === null ? null : humanizeToken(icon) },
		{ label: "Color", value: color === null ? null : humanizeToken(color) },
	];
	const after = facts(offered);
	return facts(ours).flatMap(({ label, value }, index) => {
		const next = after[index]?.value ?? null;
		return value === next ? [] : [{ label, ours: value, offered: next }];
	});
}
