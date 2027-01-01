/**
 * The first link of each page for a keyboard: "Skip to main content".
 *
 * **Use it** once, in the root route, before the navigation.
 * **Not for** a jump inside a page: use a link to the section, or `SectionIndex` on a long page.
 *
 * It stays above the viewport until it has focus. It does not use `sr-only focus:not-sr-only`: that pair
 * resets `position`, so the focused link would drop into the flow of the page behind the fixed sidebar,
 * where a keyboard user presses Tab and sees nothing (WCAG 2.2 SC 2.4.1, 2.4.7, 2.4.11).
 */
export function SkipToContent() {
	return (
		<a
			href="#main-content"
			target="_self"
			className="fixed top-4 left-4 z-[100] -translate-y-24 rounded-md bg-background px-4 py-2 text-sm font-medium text-foreground shadow-lg ring-2 ring-ring focus:translate-y-0"
		>
			Skip to main content
		</a>
	);
}
