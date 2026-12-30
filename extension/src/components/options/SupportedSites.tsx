import { providerGrammar } from "@/integrations/items/grammar";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { WORK_PAGE_PROVIDERS } from "~/shared/work-url";

const grammar = providerGrammar({ kinds: [] });

/** The page types the extension recognizes, independent of anyone's workspace connections. */
export function SupportedSites() {
	return (
		<div className="flex flex-wrap gap-3">
			{WORK_PAGE_PROVIDERS.map((provider) => (
				<SourceLabel key={provider} source={grammar.source({ provider })} />
			))}
		</div>
	);
}
