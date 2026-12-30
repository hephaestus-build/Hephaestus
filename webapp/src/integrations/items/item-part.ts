import type { GetWorkItemResponse } from "@/api/types.gen";
import { byProvider } from "@/integrations/registry";

/** Only the tool can name a location that the reader can open on this item. */
export function partLabel(anchor: string, response: GetWorkItemResponse): string | null {
	return (
		byProvider.get(response.item.reference.origin.provider)?.partLabel?.(anchor, response) ?? null
	);
}
