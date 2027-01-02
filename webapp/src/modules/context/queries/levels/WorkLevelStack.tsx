import type { ReactNode } from "react";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath, LevelTrailEntry } from "@/components/patterns/details/drawer/DetailPath";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";

import {
	levelContextAt,
	type WorkLevel,
	type WorkLevelContext,
	type WorkLevelKind,
} from "@/domain/items/levels/level-kinds";

/** Where a level stands in the stack: what its header takes, and the levels behind it. */
export interface WorkLevelAt {
	/** True below the top level, where dismissing returns to the level behind. */
	nested: boolean;
	path: LevelPath;
	/** 0 is the first level over the page. */
	depth: number;
	/** The nearest level of each kind behind this one, by id. */
	context: WorkLevelContext;
}

export type WorkLevelRenderers<TKind extends WorkLevelKind> = {
	[Kind in TKind]?: (entry: WorkLevel<Kind>, at: WorkLevelAt) => ReactNode;
};

export interface WorkLevelStackProps<TKind extends WorkLevelKind> {
	/** The open levels, outermost first, from `parseWorkLevels`. */
	stack: WorkLevel<TKind>[];
	/** Called with the depth to close down to, such as `useDetailStack().close`. */
	onClose: (depth: number) => void;
	/** The page under the stack: the first crumb of every path. */
	pageLabel: string;
	/** The name of a level behind another: a person's name, "atlas/api", "#231". */
	labelOf: (entry: WorkLevel<TKind>, index: number) => string;
	/** The id of the heading that takes focus when the row that opened the stack has left the page. */
	removedFocusId?: string;
	/** Kinds that hold a draft and close without the exit animation. */
	guardedKinds?: readonly TKind[];
	/** What every level shows under its body. */
	footer?: (entry: WorkLevel<TKind>) => ReactNode;
	/**
	 * What the level in front replaced, oldest first, from `useWorkTrail`. Its header names the last
	 * one as the way back. Give each entry the mark that the header of its thing shows.
	 */
	trail?: LevelTrailEntry[];
	/** Returns to an entry of `trail`, by its index. */
	onBackTo?: (index: number) => void;
	/** One renderer for each kind that the page opens. */
	levels: WorkLevelRenderers<TKind>;
}

/**
 * The levels that a work page opens over itself: one stack on every page, with the same path and
 * the same ways back. A level whose kind the page does not render ends the stack, so that no empty
 * drawer opens over the levels before it.
 */
export function WorkLevelStack<TKind extends WorkLevelKind>({
	stack,
	onClose,
	pageLabel,
	labelOf,
	removedFocusId,
	guardedKinds,
	footer,
	trail,
	onBackTo,
	levels,
}: WorkLevelStackProps<TKind>) {
	const end = stack.findIndex(({ kind }) => levels[kind] === undefined);
	const shown = end === -1 ? stack : stack.slice(0, end);
	// The trail is the way to the level in front of the address. A cut stack does not show that level.
	const wayBack =
		end === -1 && trail !== undefined && trail.length > 0 && onBackTo !== undefined
			? { entries: trail, onBackTo }
			: undefined;
	const pathAt = levelPathAt(shown, { pageLabel, labelOf });
	return (
		<DetailDrawerStack
			stack={shown}
			onClose={onClose}
			removedFocusId={removedFocusId}
			guardedKinds={guardedKinds}
			footer={footer}
		>
			{(entry, level): ReactNode => {
				const { behind, onClose: closeTo } = pathAt(level);
				return renderLevel(levels, entry, {
					nested: level.nested,
					depth: level.depth,
					context: levelContextAt(shown, level.depth),
					path: {
						onClose: closeTo,
						trail: level.depth === shown.length - 1 ? wayBack : undefined,
						// Only an organization, group or team and the page are not a person or their work (ADR 0170).
						behind: behind.map((crumb) => ({
							...crumb,
							personal: crumb.depth > 0 && shown[crumb.depth - 1]?.kind !== "structure",
						})),
					},
				});
			}}
		</DetailDrawerStack>
	);
}

function renderLevel<TKind extends WorkLevelKind, Kind extends TKind>(
	levels: WorkLevelRenderers<TKind>,
	entry: WorkLevel<Kind>,
	at: WorkLevelAt,
): ReactNode {
	return levels[entry.kind]?.(entry, at);
}
