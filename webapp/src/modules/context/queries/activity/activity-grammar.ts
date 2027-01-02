import { useArtwork } from "@/domain/integrations/artwork";
import { byProvider } from "@/domain/integrations/registry";
import type { ActivityGrammar } from "./activity-kind-defs";

export function useActivityGrammar(provider?: string): ActivityGrammar {
	return {
		adapter: provider === undefined ? undefined : byProvider.get(provider),
		artwork: useArtwork(provider),
	};
}
