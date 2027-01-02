import type { LearningCatalogItem } from "@/api/types.gen";

import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Badge } from "@/components/ui/badge";

import { CATALOG_STATE_DEFS } from "./catalog-entry";

/** What sets an entry of the catalog apart: no workspace can take it, or its text is not the one from Hephaestus. */
export function CatalogEntryBadges({
	entry: { offered, state },
}: {
	entry: Pick<LearningCatalogItem, "offered" | "state">;
}) {
	return (
		<>
			{!offered && <Badge variant="outline">Excluded</Badge>}
			{state !== "RELEASED" && <StatusBadge def={definitionFor(CATALOG_STATE_DEFS, state)} />}
		</>
	);
}
