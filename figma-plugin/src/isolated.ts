/**
 * Wraps text that a person wrote in first-strong isolate marks. A direction mark in the text, such as a right-to-left
 * override, then cannot reorder the text that a string puts around it, such as a version number or a time. The webapp
 * has the same function; the plugin keeps its own copy, as it imports nothing from the webapp.
 */
export function isolated(text: string): string {
	return `\u2068${text}\u2069`;
}
