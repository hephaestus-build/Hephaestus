import { ItemReference } from "@/integrations/items/ItemReference";
import { WorkReference } from "@/integrations/items/WorkRow";
import { typeOfReference } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";

import type { OverviewItem, OverviewLinks } from "./work-overview";

export interface OverviewWorkProps extends Pick<OverviewLinks, "itemLink"> {
	item: OverviewItem;
	/** The part of the work that the link opens: a line, a message, a passage. */
	at?: string;
}

/** One piece of work as its tool draws it: state, number and title, with its link. */
export function OverviewWork({ item, at, itemLink }: OverviewWorkProps) {
	const drawn = item.work ?? (isVisibleReference(item.reference) ? item.reference : undefined);
	if (drawn === undefined) {
		return <ItemReference to={item.reference} interactive={false} />;
	}
	const type = isVisibleReference(item.reference) ? typeOfReference(item.reference) : undefined;
	const link = itemLink?.(item.id, at, type);
	return <WorkReference item={drawn} itemLink={link === undefined ? undefined : () => link} />;
}
