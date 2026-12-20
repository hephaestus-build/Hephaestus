const FIRST_ISOLATE = 0x20_66;
const LAST_ISOLATE = 0x20_68;
const POP_ISOLATE = "\u2069";
/**
 * The characters that the bidi algorithm reads as the end of a paragraph (class B) or of a segment (class S). A
 * paragraph break ends every isolate, and a segment break takes the direction of the paragraph, not of the isolate.
 */
const BREAKS = new Set([0x09, 0x0a, 0x0b, 0x0d, 0x1c, 0x1d, 0x1e, 0x1f, 0x85, 0x20_29]);

/**
 * Wraps text that a person or a provider wrote in first-strong isolate marks. A direction mark in the text, such as a
 * right-to-left override, or right-to-left text then cannot reorder the words that a sentence puts around it. Use it
 * where code builds a sentence around a written value. A value that stands alone in its own element needs none, and
 * a catalog message puts the marks in its pattern.
 *
 * The end mark closes every embedding and override that the text opened. So that it closes the isolate it was written
 * for, an end mark in the text that closes nothing is dropped, and an isolate that the text leaves open is closed. A
 * paragraph or segment break would act outside the isolate, so it becomes a space.
 *
 * Keep this function the same in its two sister copies: `webapp/src/lib/isolate-text.ts` and
 * `figma-plugin/src/isolated.ts`. Neither tree can import the other, so a fix reaches all three by hand.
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

/** Written values as a list inside a sentence: each one isolated, so no value reorders its neighbours. */
export function isolatedList(values: readonly string[]): string {
	return values.map(isolated).join(", ");
}
