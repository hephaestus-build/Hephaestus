/** One or more attributes by name alone, such as `[hidden], [data-agent-hidden]`. */
const ATTRIBUTE_NAMES = /^\[[a-z-]+\](?:, \[[a-z-]+\])*$/u;

/**
 * Answers `closest` for a list of attribute names with a walk over the parents, and returns what puts
 * jsdom's own `closest` back. jsdom runs its whole selector engine on every ancestor of the element,
 * and the page tools ask this question for each element of the page after each change. Every other
 * selector still goes to jsdom.
 */
export function withAttributeClosest(): () => void {
	const original = Object.getOwnPropertyDescriptor(Element.prototype, "closest");
	if (original === undefined) {
		throw new Error("This environment has no Element.prototype.closest");
	}
	const ask: unknown = original.value;
	if (typeof ask !== "function") {
		throw new TypeError("Element.prototype.closest is not a function");
	}
	const lists = new Map<string, string[] | undefined>();
	const namesIn = (selectors: string) => {
		if (!lists.has(selectors)) {
			lists.set(
				selectors,
				ATTRIBUTE_NAMES.test(selectors)
					? selectors.split(", ").map((selector) => selector.slice(1, -1))
					: undefined,
			);
		}
		return lists.get(selectors);
	};
	Object.defineProperty(Element.prototype, "closest", {
		...original,
		value(this: Element, selectors: string): unknown {
			const names = namesIn(selectors);
			return names === undefined ? Reflect.apply(ask, this, [selectors]) : closestWith(this, names);
		},
	});
	return () => {
		Object.defineProperty(Element.prototype, "closest", original);
	};
}

function closestWith(element: Element, names: readonly string[]): Element | null {
	for (let at: Element | null = element; at !== null; at = at.parentElement) {
		for (const name of names) {
			if (at.hasAttribute(name)) {
				return at;
			}
		}
	}
	return null;
}
