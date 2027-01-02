import type { VisibleReference } from "@/api/types.gen";

import { useWorkGlyph } from "./artwork";
import type { LibraryAdapter } from "./contract/define-integration";

export { useArtwork, useWorkGlyph } from "./artwork";
export { displayHost } from "./tools";

/** A mark needs neither the tool's state vocabulary nor its native views. */
export const adapters = Object.values(
	import.meta.glob<LibraryAdapter>("../../integrations/*/integration.ts", {
		eager: true,
		import: "adapter",
	}),
).sort((a, b) => (a.order ?? Infinity) - (b.order ?? Infinity));

export const byProvider = new Map(adapters.map((adapter) => [adapter.provider, adapter]));
if (byProvider.size !== adapters.length) {
	throw new Error("Duplicate integration provider");
}

const workTypes = adapters.flatMap(({ provider, name, activityMeasures = [] }) =>
	activityMeasures.map((type) => ({ ...type, provider, tool: name })),
);
const byKind = new Map(workTypes.map((type) => [type.kind, type]));
if (byKind.size !== workTypes.length) {
	throw new Error("Duplicate work type");
}

export function workTypeOfKind(kind: string) {
	return byKind.get(kind);
}

export function workType(provider: string, kind: string) {
	return byProvider.get(provider)?.activityMeasures?.find((type) => type.kind === kind);
}

/**
 * The type of the work that a reference names, such as `github.pull_request`. A kind that its tool
 * does not list has none.
 */
export function typeOfReference({ origin, kind }: Pick<VisibleReference, "origin" | "kind">) {
	return workType(origin.provider, kind)?.kind;
}

export function useScopeGlyph(provider: string | undefined) {
	const kind = provider === undefined ? undefined : byProvider.get(provider)?.scopeKind;
	return useWorkGlyph(kind ?? "tool", provider);
}
