import { Link, type LinkComponentProps, useSearch } from "@tanstack/react-router";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { useSearchState } from "@/lib/search-params";

import type { WorkLevel } from "./level-kinds";
import { workLevelSteps } from "./work-trail";

export type WorkLevelLinkProps = Omit<
	LinkComponentProps,
	"to" | "search" | "resetScroll" | "state" | "replace"
> & {
	/**
	 * Search params that belong to the level in front after the link, such as the reason an item was
	 * opened. They are written with the last level.
	 */
	levelSearch?: Record<string, unknown>;
	/**
	 * The level is the row before or after the one in front. It takes that level's place in the
	 * same history entry, so the trail does not grow and closing still returns to the rows.
	 */
	inPlace?: boolean;
} & (
		| {
				/** The level to open, where its kind belongs in the stack. */
				level: WorkLevel;
				levels?: never;
		  }
		| {
				/** Levels to open in turn, such as an item and one of its lines from another area. */
				levels: readonly WorkLevel[];
				level?: never;
		  }
	);

/**
 * The link to a work level, on every page: a real link to the current route whose address is the
 * stack after the level is placed (`placeWorkLevel`). A level that opens over the stack is a push.
 * A level that takes the place of another is a step of its own in history, and the level it
 * replaced goes on the trail (`workLevelSteps`). A link to the level in front changes nothing.
 */
export function WorkLevelLink({
	level,
	levels,
	levelSearch,
	inPlace = false,
	onClick,
	...props
}: WorkLevelLinkProps) {
	const current = useSearch({ strict: false, select: (search) => stackInSearch(search.detail) });
	const setSearch = useSearchState();
	const steps = workLevelSteps(current, levels ?? [level]);
	const last = steps.at(-1);
	return (
		<Link
			to="."
			activeOptions={{ exact: true, includeSearch: last !== undefined }}
			search={(previous: Record<string, unknown>) => ({
				...previous,
				...levelSearch,
				...(last !== undefined && { detail: last.detail }),
			})}
			state={(previous) => (inPlace ? previous : (last?.state(previous) ?? previous))}
			replace={inPlace || last === undefined}
			resetScroll={false}
			{...props}
			onClick={(event) => {
				onClick?.(event);
				// One navigation is one history entry. Two levels need two, so that Back closes one at
				// a time. A modified click still opens the address in a new tab.
				if (
					steps.length < 2 ||
					event.defaultPrevented ||
					event.button !== 0 ||
					event.metaKey ||
					event.ctrlKey ||
					event.shiftKey ||
					event.altKey
				) {
					return;
				}
				event.preventDefault();
				void (async () => {
					for (const step of steps) {
						await setSearch(
							(previous) => ({
								...previous,
								...(step === last && levelSearch),
								detail: step.detail,
							}),
							{ state: step.state },
						);
					}
				})();
			}}
		/>
	);
}
