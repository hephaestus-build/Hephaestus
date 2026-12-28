import { useState } from "react";

import { sectionIsOpen, storeFolded } from "./section-fold-storage";

export { forgetSectionFold } from "./section-fold-storage";

/**
 * Whether a foldable section is open, remembered in this browser per page and section. A reading
 * preference, not part of what a shared link points at. Until the reader opens or folds it, the
 * section shows `defaultOpen`. Without a key the section is always open.
 */
export function useSectionOpen(
	key: string | undefined,
	{ defaultOpen = true }: { defaultOpen?: boolean } = {},
): [boolean, (open: boolean) => void] {
	const initial = (forKey: string | undefined) => sectionIsOpen(forKey, defaultOpen);
	const [state, setState] = useState(() => ({ key, open: initial(key) }));
	// A key that arrives after the first render, such as one that names the signed-in account, reads
	// its own stored choice.
	if (state.key !== key) {
		setState({ key, open: initial(key) });
	}
	return [
		state.key === key ? state.open : initial(key),
		(next) => {
			setState({ key, open: next });
			if (key !== undefined) {
				storeFolded(key, !next);
			}
		},
	];
}
