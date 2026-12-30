import { createElement, lazy, Suspense } from "react";
import {
	nativeViews,
	type Glyph,
	type NativeActivity,
	type Artwork,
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

const WorkContent = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.WorkContent };
});

const BoardFacts = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.BoardFacts };
});

// The reviewed selection has no lifecycle. Dev Mode applies to design nodes in a file.
export const adapter = {
	workDetail({ figma }, level) {
		if (!figma) {
			return;
		}
		return {
			content: createElement(WorkContent, { detail: figma, level }),
			sidebar: createElement(
				Suspense,
				{ fallback: null },
				createElement(BoardFacts, { detail: figma }),
			),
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
