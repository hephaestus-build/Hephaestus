import { nativeViews, type Glyph, type LibraryAdapter } from "@/integrations/define-integration";
import { Mark } from "@/integrations/figma/components/Mark";
import { nativeState } from "@/integrations/figma/components/states";
import { glyph, type SymbolName } from "@/integrations/figma/foundations/glyphs";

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

// The reviewed selection has no lifecycle. Dev Mode applies to design nodes in a file.
export const adapter = {
	...nativeViews(async () => import("@/integrations/figma/items/board/Preview")),
	provider: "FIGMA",
	name: "Figma",
	mark: Mark,
	kind: (kind: string) => glyphs.get(kind),
	state(kind: string, code: string) {
		const state = nativeState(kind, code);
		const layer = glyphs.get(kind);
		return state?.handoff?.status === "NONE" && layer ? { ...state, icon: layer } : state;
	},
} satisfies LibraryAdapter;
