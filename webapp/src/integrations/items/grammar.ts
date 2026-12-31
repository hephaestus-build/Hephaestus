import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { workGlyph } from "@/integrations/artwork";
import type { Tool } from "@/integrations/define-integration";
import { tools } from "@/integrations/tools";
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
	extra: readonly Tool[] = [],
) {
	const byProvider = new Map([...tools, ...extra].map((tool) => [tool.provider, tool]));
	const vocabulary = new Map<string, Map<string, WorkOption>>();
	for (const option of options.kinds) {
		const kinds = vocabulary.get(option.provider) ?? new Map<string, WorkOption>();
		kinds.set(option.kind, option);
		vocabulary.set(option.provider, kinds);
	}

	function source(facts: Origin) {
		const tool = hasText(facts.provider) ? byProvider.get(facts.provider) : undefined;
		const server = hasText(facts.host) ? facts.host : address(facts.serverUrl)?.host;
		return {
			provider: facts.provider,
			connectionId: facts.connectionId,
			server,
			name: tool?.name ?? (hasText(facts.name) ? facts.name : "Source unknown"),

			mark: tool?.mark,
		};
	}

	function kind(facts: { kind: string; provider?: string }) {
		const tool = hasText(facts.provider) ? byProvider.get(facts.provider) : undefined;
		const option = hasText(facts.provider)
			? vocabulary.get(facts.provider)?.get(facts.kind)
			: undefined;
		return {
			key: facts.kind,
			provider: facts.provider,
			name: option?.name ?? tool?.nouns?.get(facts.kind) ?? collective(facts.kind),
			option,
			icon: tool?.mark ?? workGlyph(facts.kind),
		};
	}

	return { source, kind };
}

type Grammar = ReturnType<typeof providerGrammar>;
export type Source = ReturnType<Grammar["source"]>;
export type WorkKind = ReturnType<Grammar["kind"]>;
