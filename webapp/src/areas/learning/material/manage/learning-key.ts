const MIN_KEY_LENGTH = 3;
export const MAX_KEY_LENGTH = 64;
const KEY_SHAPE = /^[a-z0-9]+(?:-[a-z0-9]+)*$/u;

/** A key for a new competency or practice from its name: the words in lowercase with hyphens between them. */
export function proposeLearningKey(name: string): string {
	return name
		.normalize("NFD")
		.replaceAll(/[\u0300-\u036F]/gu, "")
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replace(/^-/u, "")
		.slice(0, MAX_KEY_LENGTH)
		.replace(/-$/u, "");
}

/** How to correct a key that the server would refuse, or `null`. */
export function learningKeyProblem(key: string, keysInUse: ReadonlySet<string>): string | null {
	if (key.length < MIN_KEY_LENGTH || key.length > MAX_KEY_LENGTH || !KEY_SHAPE.test(key)) {
		return "Use 3 to 64 lowercase letters and digits, with single hyphens between them.";
	}
	return keysInUse.has(key)
		? "A competency or a practice of this workspace has this key. Choose another."
		: null;
}
