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

import type { Artwork, Glyph, Tool } from "./define-integration";
import { toolByProvider } from "./tools";

const files = import.meta.glob<Artwork>("./*/artwork.ts", { import: "adapter" });
const loads = new Map(
	Object.entries(import.meta.glob<Tool>("./*/tool.ts", { eager: true, import: "tool" })).flatMap(
		([path, { provider }]) => {
			const load = files[path.replace("tool.ts", "artwork.ts")];
			return load ? [[provider, load] as const] : [];
		},
	),
);

/** The native icons, states and views of a tool. They load when a page first draws one of them. */
export async function loadArtwork(provider: string) {
	return loads.get(provider)?.();
}

/** Every artwork that has loaded, by its provider. A load replaces the map, so a reader sees the change. */
let loadedArtwork: ReadonlyMap<string, Artwork> = new Map();

function artworkStore(load?: () => Promise<Artwork>, provider?: string) {
	let value: Artwork | undefined;
	let pending: Promise<void> | undefined;
	const listeners = new Set<() => void>();
	async function resolve(start: () => Promise<Artwork>) {
		try {
			value = await start();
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
	Array.from(loads, ([provider, load]) => [provider, artworkStore(load, provider)]),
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
		(provider === undefined ? undefined : toolByProvider.get(provider)?.mark) ??
		workGlyph(kind)
	);
}
