import type { CatalogRef } from "@/api/types.gen";
import { countOf } from "@/lib/text";

import { typeNoun } from "./entry-words";

/** The words on the button that takes an entry, with the number of entries that come along. */
export const takeLabel = (along: number) =>
	along === 0 ? "Take" : `Take with ${countOf(along, "more", "more")}`;

/** What an agent confirms before it takes an entry. */
export const takeConfirmation = (name: string) =>
	`Add “${name}” to Learning of this workspace. Members see it at once.`;

/** Why the catalog's entry cannot be taken. The one that has the key can be of any type. */
export function KeyInUse({ entry }: { entry: Pick<CatalogRef, "key" | "type"> }) {
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			Something else in Learning of this workspace has the key{" "}
			<span className="font-mono text-xs">{entry.key}</span>, so this {typeNoun(entry.type)} cannot
			be taken.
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
