/** A grid can fit the viewport while reducing a paragraph to one letter per line. */
export function narrowColumns(root: Element) {
	const problems = new Set<string>();
	const text = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
	const range = document.createRange();
	for (let node = text.nextNode(); node; node = text.nextNode()) {
		const value = node.textContent?.trim();
		const element = node.parentElement;
		if (
			!element ||
			value === undefined ||
			value.length < 24 ||
			element.closest("style,svg,.sr-only,pre,code") ||
			!element.checkVisibility({ visibilityProperty: true })
		) {
			continue;
		}
		range.selectNodeContents(node);
		const lines = [...range.getClientRects()].filter((rect) => rect.width > 0);
		if (lines.length < 3 || value.length / lines.length >= 10) {
			continue;
		}
		const width = Math.max(...lines.map((rect) => rect.width));
		const size = Number.parseFloat(getComputedStyle(element).fontSize);
		if (width < size * 6) {
			const label = element.closest("[aria-label]")?.getAttribute("aria-label") ?? "";
			problems.add(
				`${label} · ${value.slice(0, 40)} · ${Math.round(width)} px across ${lines.length} lines`,
			);
		}
	}
	return [...problems];
}
