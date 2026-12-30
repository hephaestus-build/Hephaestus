import { createElement, lazy } from "react";
import {
	nativeViews,
	type Glyph,
	type NativeActivity,
	type Artwork,
	type ItemParts,
} from "@/integrations/define-integration";
import { nativeState } from "@/integrations/figma/components/states";
import { glyph, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import { adapter as integration, activityNouns } from "./integration";

const activities = new Map<string, NativeActivity>([
	[
		"SUBMITTED",
		{
			label: "Submitted",
			icon: glyph("jam"),
			noun: activityNouns.SUBMITTED,
			decisive: true,
		},
	],
]);

const kinds = new Map<string, SymbolName>([
	["design.board", "jam"],
	["design.file", "design"],
	["design.branch", "branch"],
	["design.page", "page"],
	["design.frame", "frame"],
	["design.component", "component"],
	["design.comment", "comment"],
	["design.version", "version"],
	["design.folder", "folder"],
	["design.instance", "instance"],
	["design.variable", "variable"],
	["design.component_set", "set"],
	["design.variant", "variant"],
	["design.prototype", "play"],
]);

// The board endpoint uses short names. The selection index qualifies the same elements.
for (const kind of ["section", "sticky", "shape", "connector", "table", "cell", "text"] as const) {
	kinds.set(kind, kind);
	kinds.set(`figma.${kind}`, kind);
	kinds.set(`design.${kind}`, kind);
}

export function symbolFor(kind: string) {
	return kinds.get(kind);
}
const glyphs = new Map<string, Glyph>(Array.from(kinds, ([kind, name]) => [kind, glyph(name)]));

const noted = (text: string) => text.trim() !== "";

const BoardPart = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.BoardPart };
});

const WorkPage = lazy(async () => {
	const page = await import("./components/WorkPage");
	return { default: page.WorkPage };
});

// The reviewed selection has no lifecycle. Dev Mode applies to design nodes in a file.
export const adapter = {
	workDetail({ figma }) {
		if (!figma) {
			return;
		}
		return {
			renderItem: (parts: ItemParts) => createElement(WorkPage, { ...parts, detail: figma }),
			// `section:<sectionId>` is one section. `sticky:<elementId>` is one sticky note in its section.
			renderPart(anchor: string) {
				const [kind, ...rest] = anchor.split(":");
				const id = rest.join(":");
				if (kind !== "section" && kind !== "sticky") {
					return;
				}
				const section = figma.sections.find((entry) =>
					kind === "section"
						? entry.id === id &&
							(entry.notes.some(noted) || entry.elements.some(({ text }) => noted(text)))
						: entry.elements.some(
								(element) => element.id === id && element.kind === "sticky" && noted(element.text),
							),
				);
				return (
					section &&
					createElement(BoardPart, { section, elementId: kind === "sticky" ? id : undefined })
				);
			},
		};
	},
	...integration,
	activity: (kind: string) => activities.get(kind),
	...nativeViews(async () => import("@/integrations/figma/items/board/Preview")),

	kind: (kind: string) => glyphs.get(kind),
	state(kind: string, code: string) {
		const state = nativeState(kind, code);
		const layer = glyphs.get(kind);
		return state?.handoff?.status === "NONE" && layer ? { ...state, icon: layer } : state;
	},
} satisfies Artwork;
