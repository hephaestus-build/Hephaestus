import type { ReactElement, ReactNode } from "react";

import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";

import {
	type StructureIdentity,
	structureFacts,
	structureMark,
	structureStanding,
} from "./structure-header-parts";

export interface StructureLevelHeaderProps extends StructureIdentity {
	/** True below the top level, where dismissing returns to the level behind. */
	nested?: boolean;
	/** Where the level sits, from `WorkLevelStack`. */
	path: LevelPath;
	/** Previous and next row of the list under the stack. */
	step?: LevelStep;
	/** The actions of the level, such as `LevelActions`. */
	actions?: ReactNode;
	/** A small picture beside the name. It wraps below on a narrow level. */
	aside?: ReactElement;
	/** The structure is on the way. The header keeps its shape. */
	loading?: boolean;
}

/**
 * An organization, group, team or other structure as a level: its picture and name first, then what it is in its tool's word and where it
 * sits, then people, open work and the last activity.
 */
export function StructureLevelHeader({
	nested,
	path,
	step,
	actions,
	aside,
	loading = false,
	...identity
}: StructureLevelHeaderProps) {
	return (
		<LevelHeader
			nested={nested}
			path={path}
			current={identity.kind}
			title={identity.structure.name}
			mark={structureMark(identity, loading)}
			chips={loading ? undefined : structureStanding(identity)}
			facts={loading ? [] : structureFacts(identity)}
			step={step}
			actions={actions}
			aside={aside}
			loading={loading}
		/>
	);
}
