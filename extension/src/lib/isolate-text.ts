/**
 * Wraps text that a person or a provider wrote in first-strong isolate marks. A direction mark in the
 * text, such as a right-to-left override, or right-to-left text then cannot reorder the words that a
 * sentence puts around it. Use it where code builds a sentence around a written value. A value that
 * stands alone in its own element needs none, and a catalog message puts the marks in its pattern.
 */
export function isolated(text: string): string {
	return `\u2068${text}\u2069`;
}

/** Written values as a list inside a sentence: each one isolated, so no value reorders its neighbours. */
export function isolatedList(values: readonly string[]): string {
	return values.map(isolated).join(", ");
}
