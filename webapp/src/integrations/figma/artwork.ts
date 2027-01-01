import { lazy } from "react";
import type {
	Glyph,
	NativeActivity,
	Artwork,
} from "@/domain/integrations/contract/define-integration";
import { nativeState } from "@/integrations/figma/components/states";
import { glyph, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import { activityNouns } from "./declaration/vocabulary";
import { tool } from "./tool";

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
	["figma.file", "design"],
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
	sourceSummary: lazy(async () => {
		const { SourceSummary } = await import("./components/SourceSummary");
		return { default: SourceSummary };
	}),
	...tool,
	activity: (kind: string) => activities.get(kind),

	kind: (kind: string) => glyphs.get(kind),
	state(kind: string, code: string) {
		const state = nativeState(kind, code);
		const layer = glyphs.get(kind);
		return state?.handoff?.status === "NONE" && layer ? { ...state, icon: layer } : state;
	},
} satisfies Artwork;
