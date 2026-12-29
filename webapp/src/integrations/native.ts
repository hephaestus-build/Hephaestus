import type { RefFacts } from "@/integrations/items/ItemReference";
import type { Visible, PlaceReference } from "@/lib/item-reference";

export interface NativeProps {
	to: Visible & { place?: PlaceReference };
	facts?: RefFacts;
}
