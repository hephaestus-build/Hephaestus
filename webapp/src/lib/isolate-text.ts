/**
 * Wraps text that a person wrote in first-strong isolate marks. A direction mark in the text, such as a right-to-left
 * override, then cannot reorder the text that a string puts around it, such as a version number or a time. Use it
 * where a string carries the text into a sink that takes no element, such as a dialog title or an accessible name;
 * in markup, `<bdi>` does the same.
 */
export function isolated(text: string): string {
	return `\u2068${text}\u2069`;
}
