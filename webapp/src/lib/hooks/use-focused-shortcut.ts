import { useShortcut, type ShortcutHandler } from "@ui-sdk/react/shortcuts";
import type { RefObject } from "react";

/** A form or side panel owns its shortcut only while focus stays inside, including in its text fields. */
export function useFocusedShortcut(
	region: RefObject<HTMLElement | null>,
	keys: string | null,
	run: ShortcutHandler,
	{ allowInInput = true } = {},
) {
	useShortcut(keys, run, {
		layer: region,
		allowInInput,
		when: () => region.current?.contains(document.activeElement) === true,
	});
}
