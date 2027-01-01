import type { GetWorkItemResponse } from "@/api/types.gen";
import type { OwnItem } from "@/domain/integrations/contract/define-integration";
import { byProvider } from "@/domain/integrations/registry";

/** Only the tool can name a location that the reader can open on this item. */
export function partLabel(anchor: string, opened: GetWorkItemResponse | OwnItem): string | null {
	if ("detail" in opened) {
		return opened.partLabel?.(anchor) ?? null;
	}
	return byProvider.get(opened.item.reference.origin.provider)?.partLabel?.(anchor, opened) ?? null;
}
