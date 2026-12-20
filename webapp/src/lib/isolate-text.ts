const FIRST_ISOLATE = 0x20_66;
const LAST_ISOLATE = 0x20_68;
const POP_ISOLATE = "\u2069";

/**
 * Wraps text that a person wrote in first-strong isolate marks. A direction mark in the text, such as a right-to-left
 * override, then cannot reorder the text that a string puts around it, such as a version number or a time. Use it
 * where a string carries the text into a sink that takes no element, such as a dialog title or an accessible name;
 * in markup, `<bdi>` does the same. The Figma plugin keeps its own copy, as it imports nothing from the webapp.
 *
 * The end mark closes every embedding and override that the text opened. So that it closes the isolate it was written
 * for, an end mark in the text that closes nothing is dropped, and an isolate that the text leaves open is closed.
 */
export function isolated(text: string): string {
	let open = 0;
	let balanced = "";
	for (const character of text) {
		const code = character.codePointAt(0) ?? 0;
		if (code >= FIRST_ISOLATE && code <= LAST_ISOLATE) {
			open += 1;
		} else if (character === POP_ISOLATE) {
			if (open === 0) {
				continue;
			}
			open -= 1;
		}
		balanced += character;
	}
	return `\u2068${balanced}${POP_ISOLATE.repeat(open)}${POP_ISOLATE}`;
}
