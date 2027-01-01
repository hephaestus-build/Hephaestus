import { countOf } from "@/lib/text";

import type { CatalogRef } from "./learning-api";
import { learningKindName } from "./learning-words";

/** The server takes an entry that the workspace does not have, unless its key is in use. */
export const canTake = (entry: Pick<CatalogRef, "taken" | "keyInUse">) =>
	!entry.taken && !entry.keyInUse;

/** The words on the button that takes an entry. A competency brings `material` that can be taken. */
export function takeLabel(material: readonly CatalogRef[]): string {
	const practices = material.filter(canTake).length;
	return practices === 0 ? "Take" : `Take with ${countOf(practices, "practice", "practices")}`;
}

/** What an agent confirms before it takes an entry. */
export const takeConfirmation = (name: string) =>
	`Add “${name}” to Learning of this workspace. Members see it at once.`;

/**
 * Why the catalog's entry cannot be taken. The server says only that the key is in use: the entry
 * that has it can be of the other kind, and it can be one that cannot be deleted.
 */
export function KeyInUse({ entry }: { entry: Pick<CatalogRef, "key" | "kind"> }) {
	const kind = learningKindName(entry.kind).toLowerCase();
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			A competency or a practice of this workspace has the key{" "}
			<span className="font-mono text-xs">{entry.key}</span>. This {kind} of the catalog cannot be
			taken while it does.
		</p>
	);
}

/** What Restore does to an entry that the workspace took and archived. */
export function RestoreShowsIt() {
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			Members see it again as soon as you restore it.
		</p>
	);
}
