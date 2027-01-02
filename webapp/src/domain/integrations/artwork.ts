import {
	CircleDotIcon,
	FileCodeIcon,
	FileTextIcon,
	FolderGit2Icon,
	GitPullRequestIcon,
	Layers2Icon,
	LayoutDashboardIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
	ShapesIcon,
} from "lucide-react";
import { useSyncExternalStore } from "react";
import type { EvidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import type { ProviderReference } from "@/domain/items/item-reference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

import type { Artwork, Glyph, Tool } from "./contract/define-integration";
import { toolByProvider } from "./tools";

const files = import.meta.glob<Artwork>("../../integrations/*/artwork.ts", { import: "adapter" });
const loads = new Map(
	Object.entries(
		import.meta.glob<Tool>("../../integrations/*/tool.ts", { eager: true, import: "tool" }),
	).flatMap(([path, { provider }]) => {
		const load = files[path.replace("tool.ts", "artwork.ts")];
		return load ? [[provider, load] as const] : [];
	}),
);

/** The native icons, states and views of a tool. They load when a page first draws one of them. */
export async function loadArtwork(provider: string) {
	return loads.get(provider)?.();
}

function artworkStore(load?: () => Promise<Artwork>) {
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
	Array.from(loads, ([provider, load]) => [provider, artworkStore(load)]),
);
const neutral = artworkStore();

export function useArtwork(provider?: string) {
	const store = provider === undefined ? neutral : (artworkStores.get(provider) ?? neutral);
	return useSyncExternalStore(store.subscribe, store.snapshot, store.snapshot);
}

const icons = new Map<string, Glyph>([
	["github.pull_request", GitPullRequestIcon],
	["github.issue", CircleDotIcon],
	["github.pull_request_review", MessageSquareTextIcon],
	["scm.file", FileCodeIcon],
	["github.repository", FolderGit2Icon],
	["slack.thread", MessagesSquareIcon],
	["outline.document", FileTextIcon],
	["design.board", LayoutDashboardIcon],
	["figma.file", Layers2Icon],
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

/** Evidence can name a shared SCM artifact while the work names its native provider. */
export function evidenceArtwork(
	reference: ProviderReference | undefined,
	source?: EvidenceSourceDef,
) {
	const kind = source?.workKind;
	if (!isAvailableReference(reference) || kind === undefined) {
		return { kind, provider: undefined };
	}
	const { provider } = reference.origin;
	const kinds = toolByProvider.get(provider)?.evidenceKinds;
	if (kinds && reference.kind.startsWith(`${provider.toLowerCase()}.`)) {
		if (kind === "change" || kind === "issue") {
			return { kind: kinds[kind], provider };
		}
		if (kind.startsWith("scm.")) {
			return { kind, provider };
		}
	}
	return { kind, provider: reference.kind === kind ? provider : undefined };
}
