import type { IntegrationCatalogEntry } from "@/api/types.gen";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { adapters, workGlyph } from "@/integrations/registry";
import { address } from "@/lib/external-address";
import { collective } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";
import type { WorkOption } from "@/lib/work-options";

interface Origin {
	provider?: string;
	connectionId?: IntegrationCatalogEntry["connectionId"];
	serverUrl?: string;
	host?: string;
	name?: string;
}
/** Resolve vocabulary once per authorized read. A missing provider never borrows a neighbor's option. */
export function providerGrammar(
	options: { kinds: readonly WorkOption[] },
	extra: readonly LibraryAdapter[] = [],
) {
	const artwork = new Map([...adapters, ...extra].map((adapter) => [adapter.provider, adapter]));
	const vocabulary = new Map<string, Map<string, WorkOption>>();
	for (const option of options.kinds) {
		const kinds = vocabulary.get(option.provider) ?? new Map<string, WorkOption>();
		kinds.set(option.kind, option);
		vocabulary.set(option.provider, kinds);
	}

	function source(facts: Origin) {
		const adapter = hasText(facts.provider) ? artwork.get(facts.provider) : undefined;
		const server = hasText(facts.host) ? facts.host : address(facts.serverUrl)?.host;
		return {
			provider: facts.provider,
			connectionId: facts.connectionId,
			server,
			name: adapter?.name ?? (hasText(facts.name) ? facts.name : "Source unknown"),

			mark: adapter?.mark,
		};
	}

	function kind(facts: { kind: string; provider?: string }) {
		const adapter = hasText(facts.provider) ? artwork.get(facts.provider) : undefined;
		const option = hasText(facts.provider)
			? vocabulary.get(facts.provider)?.get(facts.kind)
			: undefined;
		return {
			key: facts.kind,
			provider: facts.provider,
			name: option?.name ?? adapter?.nouns?.get(facts.kind) ?? collective(facts.kind),
			option,
			icon: adapter?.mark ?? workGlyph(facts.kind),
		};
	}

	return { source, kind };
}

type Grammar = ReturnType<typeof providerGrammar>;
export type Source = ReturnType<Grammar["source"]>;
export type WorkKind = ReturnType<Grammar["kind"]>;
