import { useWorkGlyph } from "./artwork";
import type { LibraryAdapter } from "./define-integration";

export { useArtwork, useArtworks, useWorkGlyph } from "./artwork";
export { displayHost } from "./tools";

/** A mark needs neither the tool's state vocabulary nor its native views. */
export const adapters = Object.values(
	import.meta.glob<LibraryAdapter>("./*/integration.ts", { eager: true, import: "adapter" }),
).sort((a, b) => (a.order ?? Infinity) - (b.order ?? Infinity));

export const byProvider = new Map(adapters.map((adapter) => [adapter.provider, adapter]));
if (byProvider.size !== adapters.length) {
	throw new Error("Duplicate integration provider");
}

const workTypes = adapters.flatMap(({ provider, name, activityMeasures = [] }) =>
	activityMeasures.map((type) => ({ ...type, provider, tool: name })),
);
export type WorkType = (typeof workTypes)[number];
const byTypeKey = new Map(workTypes.map((type) => [type.key, type]));
if (byTypeKey.size !== workTypes.length) {
	throw new Error("Duplicate work type key");
}

export function workTypeOfKey(key: string) {
	return byTypeKey.get(key);
}

export function workType(provider: string, kind: string) {
	return byProvider
		.get(provider)
		?.activityMeasures?.find((type) => type.kind === kind || type.key === kind);
}

export function useScopeGlyph(provider: string | undefined) {
	const kind = provider === undefined ? undefined : byProvider.get(provider)?.scopeKind;
	return useWorkGlyph(kind ?? "tool", provider);
}
