import type { ReactElement, ReactNode } from "react";

import type { LevelPath } from "./DetailPath";
import { useLevelParts } from "./level-parts";

/** The neighbours of this level's record in the list under the stack. */
export interface LevelStep {
	/** What the list holds, in the singular: "pull request", "person". It names both controls. */
	noun: string;
	/** A link to the row before, without content, such as a `DetailStackLink` with `swap`. */
	previous?: ReactElement;
	/** A link to the row after, without content. */
	next?: ReactElement;
}

export interface DetailDrawerHeaderProps {
	nested?: boolean;
	path: LevelPath;
	current: string;
	/** Previous and next row of the list under the stack, at the end of the path row. */
	step?: LevelStep;
	/** The actions of the level, at the end of the path row, where they stay in view. */
	actions?: ReactNode;
	/** `current` names a person or their work, so the page tools do not read it (ADR 0170). */
	personal?: boolean;
	className?: string;
	children?: ReactNode;
}

/** Keep the dismiss action and the path together above the record, even when its title wraps. */
export function DetailDrawerHeader(props: DetailDrawerHeaderProps) {
	const { DetailDrawerHeaderView } = useLevelParts();
	return <DetailDrawerHeaderView {...props} />;
}
