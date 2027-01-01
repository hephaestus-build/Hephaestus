import type { Visible, PlaceReference } from "@/domain/items/item-reference";
import type { RefFacts } from "@/domain/items/ItemReference";

export interface NativeProps {
	to: Visible & { place?: PlaceReference };
	facts?: RefFacts;
}
