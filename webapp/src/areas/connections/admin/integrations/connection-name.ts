import type { ProviderReference } from "@/api/types.gen";
import { refText } from "@/integrations/items/sentence";

/**
 * The name of one connection among those of its tool: the account, group, or site that it reads.
 * A tool that reports none is named by the tool.
 */
export function connectionName(reference: ProviderReference) {
	return refText(("place" in reference ? reference.place : undefined) ?? reference);
}
