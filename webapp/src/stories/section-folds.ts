/** Forgets the stored folds of every section whose key starts so, so a story starts with its sections open. */
export function forgetFolds(prefix: string) {
	for (const key of Object.keys(window.localStorage)) {
		if (key.startsWith(`hephaestus:section-folded:${prefix}`)) {
			window.localStorage.removeItem(key);
		}
	}
}
