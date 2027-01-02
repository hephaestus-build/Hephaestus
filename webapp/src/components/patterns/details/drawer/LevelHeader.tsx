import type { ReactElement, ReactNode } from "react";

import type { LevelStep } from "./DetailDrawerHeader";
import type { LevelPath } from "./DetailPath";
import type { LevelInfo } from "./level-info";
import { useLevelParts } from "./level-parts";
import type { LevelFactList } from "./LevelFacts";

export interface LevelHeaderProps {
	/** True below the top level, where dismissing returns to the drawer behind. */
	nested?: boolean;
	/** Where the level sits, from the host's `levelPathAt`. */
	path: LevelPath;
	/**
	 * What this level is, as the last crumb of its path names it: "Group", "Review". A level that is
	 * its own kind — a member, an activity category, the practice editor — is named by its title.
	 */
	current: string;
	/** The record's name; a level named by what it is leaves it out and is titled by `current`. */
	title?: ReactNode;
	/** A picture of what the record is, leading the title: a group's pill, a member's avatar. */
	mark?: ReactElement;
	/** The record's standing — badges, a trend — under the title, where text-like status goes. */
	chips?: ReactNode;
	/**
	 * The facts that decide, at most three. With them the header is one block: the mark stands
	 * beside the title and the facts, and the chips follow the title on its line. An empty list
	 * keeps that block for a record whose facts are not known yet.
	 */
	facts?: LevelFactList;
	/**
	 * One line under the standing: the work, the time, where the record came from, or what the level
	 * is for. It describes the drawer, so it stays under the title even beside a `mark`.
	 */
	description?: ReactNode;
	/**
	 * What the level is for, behind an (i) beside the title rather than as a line under it, so the
	 * level starts with its content. A screen reader still hears it as the drawer's description.
	 * Built with `levelInfo`.
	 */
	info?: LevelInfo;
	/**
	 * A summary beside the title when both fit. It wraps below on narrow panels.
	 */
	aside?: ReactElement;
	/** Previous and next row of the list under the stack, at the end of the path row. */
	step?: LevelStep;
	/** The actions of the level, at the end of the path row, where they stay in view. */
	actions?: ReactNode;
	/**
	 * The record is a person or their work, so the page tools read neither its name nor its facts
	 * (ADR 0170).
	 */
	personal?: boolean;
	/** The record is on its way: its name's shape stands in, and the drawer is named by what loads. */
	loading?: boolean;
}

/**
 * The head of a record in a drawer level: the path, then the name with its mark, its status, its facts and one line of description.
 *
 * **Use it** for each level that shows a record.
 * **Not for** the head of a page: use `PageHeader`. For a head of another design, put it in `DetailDrawerHeader`.
 *
 * With `loading`, the shape of the name stands in and the drawer is named by what loads. `aside` holds a
 * summary beside the title and wraps below it on a narrow panel. `info` puts what the level is for behind
 * an (i), so the level starts with its content. `personal` keeps the name and the facts from the page tools.
 *
 * The path row stays in view. The head below it takes at most two fifths of the window height, then it
 * scrolls, so a long `description` leaves the body its room. Put a summary of more than one line in the body.
 */
export function LevelHeader(props: LevelHeaderProps) {
	const { LevelHeaderView } = useLevelParts();
	return <LevelHeaderView {...props} />;
}
