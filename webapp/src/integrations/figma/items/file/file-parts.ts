import type { FigmaPart } from "@/api/types.gen";
import { linkedFrame } from "@/integrations/figma/selection";
import { hasText } from "@/lib/text";

const CONTAINERS = new Set(["FRAME", "SECTION", "CANVAS", "COMPONENT", "INSTANCE"]);

/** A node that opens as a page of its own. A node inside an instance has an ID that no Figma link can name. */
export function opensAlone(part: FigmaPart) {
	return (
		part.partType === "node" &&
		CONTAINERS.has(part.fields.type ?? "") &&
		linkedFrame(`frame:${part.partKey}`) !== undefined
	);
}

/** One line for a part: for a node what it is and its words, for a comment its text. */
export function partText({ partType, content, fields }: FigmaPart) {
	if (partType !== "node") {
		return content;
	}
	const ends =
		fields.type === "CONNECTOR" ? `${fields.from ?? ""} → ${fields.to ?? ""}` : undefined;
	const component = hasText(fields.componentName) ? `· ${fields.componentName}` : undefined;
	return [fields.type, ends, content, component].filter(hasText).join(" ");
}

/** How many of the listed parts each part is inside. A parent comes before the parts inside it. */
export function depths(parts: readonly FigmaPart[]) {
	const found = new Map<string, number>();
	for (const { partKey, parent } of parts) {
		const outer = parent === undefined ? undefined : found.get(parent);
		found.set(partKey, outer === undefined ? 0 : outer + 1);
	}
	return found;
}

/** The words of a node, or a name made of its ID. */
export function nodeTitle(parts: readonly FigmaPart[] | undefined, node: string) {
	const words = parts?.find((part) => part.partKey === node)?.content.trim();
	return hasText(words) ? words : `Frame ${node}`;
}
