import type { Kit } from "#src/reviews/workflows/contract/kit.ts";

export const design: Kit["design"] = (result) => {
	if (result.state !== "opened" || result.common !== "design" || result.part !== "content") {
		return;
	}
	const { item, version, kind } = result;
	if (kind !== "design.board" && kind !== "figma.file") {
		return;
	}
	const content = result.content.map(({ place, content: text, kind: type }) => ({
		place,
		text,
		...(kind === "figma.file" && type === "frame" && Object.hasOwn(result.parts, "image")
			? { image: { item, version, part: "image", member: place } }
			: {}),
	}));
	return kind === "design.board"
		? { kind, content, elements: { item, version, part: "record" } }
		: { kind, content, pages: { item, version, part: "pages" } };
};
