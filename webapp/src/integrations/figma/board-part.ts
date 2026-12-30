import type { FigJamDetail } from "@/api/types.gen";

export function boardPart(anchor: string, figma: FigJamDetail) {
	const [kind, ...rest] = anchor.split(":");
	const id = rest.join(":");
	if ((kind !== "section" && kind !== "sticky") || id.trim() === "") {
		return null;
	}
	for (const section of figma.sections) {
		if (
			kind === "section" &&
			section.id === id &&
			(section.notes.some((text) => text.trim() !== "") ||
				section.elements.some((entry) => entry.text.trim() !== ""))
		) {
			return { section };
		}
		if (kind === "sticky") {
			const sticky = section.elements.find(
				(entry) => entry.id === id && entry.kind === "sticky" && entry.text.trim() !== "",
			);
			if (sticky) {
				return { section, sticky };
			}
		}
	}
	return null;
}
