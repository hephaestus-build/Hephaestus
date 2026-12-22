import type { ReactNode } from "react";

import type { LevelPath } from "@/components/layout/detail-drawer/DetailPath";
import { levelInfo } from "@/components/layout/detail-drawer/level-info";
import { LevelHeader } from "@/components/layout/detail-drawer/LevelHeader";
import { ALL_PRACTICE_GROUPS } from "@/components/practice-vocabulary/practice-group-text";
import { DrawerBody } from "@/components/ui/drawer";

export interface AllPracticeGroupsLevelProps {
	/** True when a level sits under this one; the practice profile opens it from the page. */
	nested?: boolean;
	/**
	 * Where the level sits, from the drawer. Its crumb and its title read the same: this level is
	 * its own kind.
	 */
	path: LevelPath;
	/** The "All practice groups" table, which the route draws from the standings. */
	children: ReactNode;
}

/**
 * Every practice group as a level over the practice profile: the "All practice groups" table under its
 * own heading. A row opens its group as the next level, so dismissing the group returns here.
 */
export function AllPracticeGroupsLevel({ nested, path, children }: AllPracticeGroupsLevelProps) {
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={ALL_PRACTICE_GROUPS}
				info={levelInfo({
					label: "About this level",
					lead: "Every practice this workspace reviews, sorted into its group.",
					content: (
						<p>
							Practices that need attention are named, the rest are counted. Open a group for the
							work behind it.
						</p>
					),
				})}
			/>
			<DrawerBody className="pt-2">{children}</DrawerBody>
		</>
	);
}
