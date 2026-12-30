import type { ReactElement, ReactNode } from "react";

import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";

import { type PersonIdentity, personFacts, personMark, personState } from "./person-header-parts";

export interface PersonLevelHeaderProps extends PersonIdentity {
	/** True below the top level, where dismissing returns to the level behind. */
	nested?: boolean;
	/** Where the level sits, from `WorkLevelStack`. */
	path: LevelPath;
	/** The last crumb of the path. An account that is not a person passes its own word. */
	current?: string;
	/** Previous and next row of the list under the stack. */
	step?: LevelStep;
	/** The actions of the level, such as `LevelActions`. */
	actions?: ReactNode;
	/** A small picture beside the name. It wraps below on a narrow level. */
	aside?: ReactElement;
	/** The person is on the way. The header keeps its shape. */
	loading?: boolean;
}

/** A person as a level: face and name, then accounts, memberships and the last activity. */
export function PersonLevelHeader({
	nested,
	path,
	current = "Person",
	step,
	actions,
	aside,
	loading = false,
	...person
}: PersonLevelHeaderProps) {
	return (
		<LevelHeader
			nested={nested}
			path={path}
			current={current}
			title={person.name}
			mark={personMark(person, loading)}
			chips={loading ? undefined : personState(person)}
			facts={loading ? [] : personFacts(person)}
			step={step}
			actions={actions}
			aside={aside}
			personal
			loading={loading}
		/>
	);
}
