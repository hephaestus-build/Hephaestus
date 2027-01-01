import type { RefFacts } from "@/domain/items/ItemReference";
import type { Visible, PlaceReference } from "@/domain/items/item-reference";

export interface NativeProps {
	to: Visible & { place?: PlaceReference };
	facts?: RefFacts;
}
