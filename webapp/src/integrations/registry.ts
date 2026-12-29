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

function artworkStore(load?: LibraryAdapter["artwork"]) {
	let value: Artwork | undefined;
	let pending: Promise<void> | undefined;
	const listeners = new Set<() => void>();
	async function resolve(loadArtwork: () => Promise<Artwork>) {
		try {
			value = await loadArtwork();
		} catch {
			// Keep the neutral glyph. A later mount can retry a failed chunk.
			pending = undefined;
			return;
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

const artwork = new Map(
	adapters.map((adapter) => [adapter.provider, artworkStore(adapter.artwork)]),
);
const neutral = artworkStore();

export function useArtwork(provider?: string) {
	const store = provider === undefined ? neutral : (artwork.get(provider) ?? neutral);
	return useSyncExternalStore(store.subscribe, store.snapshot, store.snapshot);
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
