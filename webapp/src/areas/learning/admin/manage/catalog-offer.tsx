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

/** Why the catalog's entry cannot be taken, and the way out. */
export function KeyInUse({ entry }: { entry: Pick<CatalogRef, "key" | "kind"> }) {
	const kind = learningKindName(entry.kind).toLowerCase();
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			This workspace has its own {kind} with the key{" "}
			<span className="font-mono text-xs">{entry.key}</span>. To take this one, delete yours first.
		</p>
	);
}
