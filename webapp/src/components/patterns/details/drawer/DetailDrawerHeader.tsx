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

/**
 * The top of a drawer level: the path and the dismiss button in one row, and the head of the record below.
 *
 * **Use it** for a level with a head of its own design. Its children are that head.
 * **Not for** a record with a name, a status and facts: use `LevelHeader`, which renders this row for you.
 *
 * The dismiss button is Back when the level covers another and Close when it is the first. `step` adds
 * the previous and the next row of the list under the stack. `actions` stay in the path row, in view.
 */
export function DetailDrawerHeader(props: DetailDrawerHeaderProps) {
	const { DetailDrawerHeaderView } = useLevelParts();
	return <DetailDrawerHeaderView {...props} />;
}
