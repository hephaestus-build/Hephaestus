const FIRST_ISOLATE = 0x20_66;
const LAST_ISOLATE = 0x20_68;
const POP_ISOLATE = "\u2069";
/**
 * The characters that the bidi algorithm reads as the end of a paragraph (class B) or of a segment (class S). A
 * paragraph break ends every isolate, and a segment break takes the direction of the paragraph, not of the isolate.
 */
const BREAKS = new Set([0x09, 0x0a, 0x0b, 0x0d, 0x1c, 0x1d, 0x1e, 0x1f, 0x85, 0x20_29]);

/**
 * Wraps text that a person wrote in first-strong isolate marks. A direction mark in the text, such as a right-to-left
 * override, then cannot reorder the text that a string puts around it, such as a version number or a time. Use it
 * where a string carries the text into a sink that takes no element, such as a dialog title or an accessible name;
 * in markup, `<bdi>` does the same. The Figma plugin keeps its own copy, as it imports nothing from the webapp.
 *
 * The end mark closes every embedding and override that the text opened. So that it closes the isolate it was written
 * for, an end mark in the text that closes nothing is dropped, and an isolate that the text leaves open is closed. A
 * paragraph or segment break would act outside the isolate, so it becomes a space.
 */
export function isolated(text: string): string {
	let open = 0;
	let balanced = "";
	for (const character of text) {
		const code = character.codePointAt(0) ?? 0;
		if (BREAKS.has(code)) {
			balanced += " ";
			continue;
		}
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
