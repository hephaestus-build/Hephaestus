import {
	CircleDotIcon,
	FileCodeIcon,
	FileTextIcon,
	FolderGit2Icon,
	GitPullRequestIcon,
	LayoutDashboardIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
	ShapesIcon,
} from "lucide-react";
import { useSyncExternalStore } from "react";
import type { Artwork, Glyph, LibraryAdapter } from "./define-integration";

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

export function displayHost(provider: string | undefined, host: string | undefined) {
	return provider !== undefined && byProvider.get(provider)?.publicHost === host?.toLowerCase()
		? undefined
		: host;
}

/** Every artwork that has loaded, by its provider. A load replaces the map, so a reader sees the change. */
let loadedArtwork: ReadonlyMap<string, Artwork> = new Map();

function artworkStore(load?: LibraryAdapter["artwork"], provider?: string) {
	let value: Artwork | undefined;
	let pending: Promise<void> | undefined;
	const listeners = new Set<() => void>();
	async function resolve(loadArtwork: () => Promise<Artwork>) {
		try {
			value = await loadArtwork();
		} catch {
			// Keep the provider mark. A later mount can retry a failed chunk.
			pending = undefined;
			return;
		}
		if (provider !== undefined) {
			loadedArtwork = new Map(loadedArtwork).set(provider, value);
		}
		for (const notify of listeners) {
			notify();
		}
	}
	return {
		snapshot: () => value,
		subscribe: (listener: () => void) => {
			listeners.add(listener);
			if (load && !value) {
				pending ??= resolve(load);
			}
			return () => listeners.delete(listener);
		},
	};
}

const artworkStores = new Map(
	adapters.map((adapter) => [adapter.provider, artworkStore(adapter.artwork, adapter.provider)]),
);
const neutral = artworkStore();

export function useArtwork(provider?: string) {
	const store = provider === undefined ? neutral : (artworkStores.get(provider) ?? neutral);
	return useSyncExternalStore(store.subscribe, store.snapshot, store.snapshot);
}

/**
 * The artwork of several tools at once, by provider, for a list that names what each tool counted
 * in that tool's own words. A tool whose artwork has not loaded yet is not in the map.
 */
export function useArtworks(providers: readonly string[]): ReadonlyMap<string, Artwork> {
	return useSyncExternalStore(
		(listener) => {
			const stops = providers.map((provider) => artworkStores.get(provider)?.subscribe(listener));
			return () => {
				for (const stop of stops) {
					stop?.();
				}
			};
		},
		() => loadedArtwork,
		() => loadedArtwork,
	);
}

const icons = new Map<string, Glyph>([
	["scm.pull_request", GitPullRequestIcon],
	["scm.issue", CircleDotIcon],
	["scm.pull_request_review", MessageSquareTextIcon],
	["scm.file", FileCodeIcon],
	["scm.repository", FolderGit2Icon],
	["chat.thread", MessagesSquareIcon],
	["docs.document", FileTextIcon],
	["design.board", LayoutDashboardIcon],
]);

export function workGlyph(kind: string) {
	return icons.get(kind) ?? ShapesIcon;
}

/** A confirmed source keeps its own mark during a cold load and after a failed import. */
export function useWorkGlyph(kind: string, provider?: string, state?: string): Glyph {
	const artwork = useArtwork(provider);
	const signal = state === undefined ? undefined : artwork?.state?.(kind, state);
	return (
		signal?.icon ??
		artwork?.kind?.(kind) ??
		(provider === undefined ? undefined : byProvider.get(provider)?.mark) ??
		workGlyph(kind)
	);
}

export function useScopeGlyph(provider: string | undefined) {
	const kind = provider === undefined ? undefined : byProvider.get(provider)?.scopeKind;
	return useWorkGlyph(kind ?? "tool", provider);
}
