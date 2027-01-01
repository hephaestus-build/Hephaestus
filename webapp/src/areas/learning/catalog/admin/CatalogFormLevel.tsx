import type { ReactNode } from "react";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";

import { CATALOG_LEVEL_LABELS, type CatalogLevelKind } from "./catalog-search";

const DESCRIPTIONS: Record<CatalogLevelKind, string> = {
	"practice-new": "Define a practice for the instance catalog.",
	"practice-edit":
		"Saving updates the instance catalog. Existing workspace copies will not change.",
	"group-new": "Groups keep related practices together in the instance catalog.",
	"group-edit": "Saving updates the instance catalog. Existing workspace copies will not change.",
};

export interface CatalogFormLevelProps {
	kind: CatalogLevelKind;
	nested?: boolean;
	path: LevelPath;
	failure?: RefreshFailure;
	children: ReactNode;
}

/** An instance-catalog editor as a drawer level. Guarded — `webapp/DESIGN.md` § Guarded levels. */
export function CatalogFormLevel({ kind, nested, path, failure, children }: CatalogFormLevelProps) {
	const loadTitle =
		kind === "practice-edit"
			? "We could not load the practice"
			: "We could not load the practice editor";
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={CATALOG_LEVEL_LABELS[kind]}
				description={DESCRIPTIONS[kind]}
			/>
			{failure && (
				<div className="shrink-0 px-6 pb-4">
					<QueryErrorAlert
						{...failure}
						title={children === undefined ? loadTitle : "We could not refresh the practice editor"}
					/>
				</div>
			)}
			{children}
		</>
	);
}
