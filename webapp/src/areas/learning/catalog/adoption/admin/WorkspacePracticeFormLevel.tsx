import type { ReactNode } from "react";

import { PRACTICE_SETUP_LEVEL_LABELS } from "@/areas/learning/catalog/adoption/admin/practice-search";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";

export interface WorkspacePracticeFormLevelProps {
	creating: boolean;
	nested?: boolean;
	/** Where the level sits, from the host's `levelPathAt`. */
	path: LevelPath;
	children: ReactNode;
}

/** The practice editor as a drawer level. Guarded — `webapp/DESIGN.md` § Guarded levels. */
export function WorkspacePracticeFormLevel({
	creating,
	nested,
	path,
	children,
}: WorkspacePracticeFormLevelProps) {
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={PRACTICE_SETUP_LEVEL_LABELS[creating ? "practice-new" : "practice-edit"]}
				description={
					creating
						? "Define a way of working and choose how it is reviewed."
						: "Update this practice’s review rules and developer guidance."
				}
			/>
			{children}
		</>
	);
}
