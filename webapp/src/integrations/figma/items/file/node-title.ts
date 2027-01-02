import type { FigmaPart } from "@/api/types.gen";
import { hasText } from "@/lib/text";

/** The words of a node, or a name made of its ID. */
export function nodeTitle(parts: readonly FigmaPart[] | undefined, node: string) {
	const words = parts?.find((part) => part.partKey === node)?.content.trim();
	return hasText(words) ? words : `Frame ${node}`;
}
