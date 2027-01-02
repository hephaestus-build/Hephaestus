import type { DesignElement, Kit } from "#src/reviews/workflows/contract/kit.ts";

export const design: Kit["design"] = (result) => {
	if (result.state !== "opened" || result.common !== "design" || result.partType !== "node") {
		return;
	}
	const { item, kind } = result;
	if (kind !== "design.board" && kind !== "figma.file") {
		return;
	}
	const content: DesignElement[] = [];
	for (const { partKey, version, content: text, fields } of result.content) {
		// A long node comes as several entries with the same key.
		const last = content.at(-1);
		if (last?.partKey === partKey) {
			last.text += text;
			continue;
		}
		content.push({
			partKey,
			text,
			...(kind === "figma.file" && fields?.type === "FRAME"
				? { image: { item, version, partType: "node", partKey, as: "picture" } }
				: {}),
		});
	}
	return { kind, content };
};
