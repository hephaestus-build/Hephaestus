import type { Tool } from "@/api/types.gen";
import { workTypeOf } from "@/lib/workspace-tools";

/**
 * The words for the types of work that a removal erases. The server names each by its key, and the
 * words are the tools' own. A type without a word says nothing to the reader, so then the list is left out.
 */
export function removedWork(tools: readonly Tool[], keys: readonly string[]): string[] {
	const words = keys.flatMap((key) => workTypeOf(tools, key)?.type.name.many ?? []);
	return words.length === keys.length ? words : [];
}
