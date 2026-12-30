import { createContext, useContext } from "react";
import { byProvider, useArtwork } from "@/integrations/registry";
import type { ActivityGrammar } from "./activity-kind-defs";

// A row can identify its own source even outside a scoped page.
export const ActivityProvider = createContext<string | undefined>(undefined);

export const ActivityDetailSource = createContext<string | undefined>(undefined);

export function useActivityGrammar(provider?: string): ActivityGrammar {
	const scope = useContext(ActivityProvider);
	const source = provider ?? scope;
	return {
		adapter: source === undefined ? undefined : byProvider.get(source),
		artwork: useArtwork(source),
	};
}
