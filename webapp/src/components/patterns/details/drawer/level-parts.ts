import { use } from "react";

import type * as LevelFrame from "./level-frame";

type LevelParts = typeof LevelFrame;

let loaded: LevelParts | undefined;
let loading: Promise<LevelParts> | undefined;

async function load(): Promise<LevelParts> {
	loaded = await import("./level-frame");
	return loaded;
}

/**
 * Loads the code that draws a level: the drawers of the stack, the header and the path row. A page
 * holds only what opens a level, and the first level to open brings this code.
 *
 * A failed load stays failed, as that of a `React.lazy` component does: `useLevelParts` then throws
 * the error to the boundary of the page, which tells the reader to reload. A new try inside a render
 * would start another load on each pass and never show the error.
 */
export async function loadLevelParts(): Promise<LevelParts> {
	loading ??= load();
	return loading;
}

/**
 * The parts of a level. Once they are loaded, this returns them without a wait, so a header inside
 * an open level never suspends. Before that the caller suspends: `DetailDrawerStack` holds the
 * boundary for its levels.
 */
export function useLevelParts(): LevelParts {
	if (loaded !== undefined) {
		return loaded;
	}
	loading ??= load();
	return use(loading);
}
