import { afterEach, beforeEach, expect, it } from "vitest";

import { withAttributeClosest } from "@/test/attribute-closest";

const PAGE = `
	<section inert><div hidden><ul data-agent-hidden><li aria-hidden="true"><button>One</button></li></ul></div></section>
	<div><svg data-ending-style=""><g><path></path></g></svg></div>
	<table><tbody><tr hidden=""><td inert=""><b data-agent-hidden="">Two</b></td></tr></tbody></table>`;

/** What `closest` answers for each element of the page, in page order. */
const answers = (selectors: string) =>
	[...document.querySelectorAll("*")].map((element) => element.closest(selectors));

const installed = (): unknown =>
	Object.getOwnPropertyDescriptor(Element.prototype, "closest")?.value;

const jsdomClosest: unknown = installed();
let restore: () => void;

beforeEach(() => {
	document.body.innerHTML = PAGE;
});

afterEach(() => {
	restore();
	document.body.replaceChildren();
});

it.for([
	"[hidden]",
	"[inert], [data-agent-hidden]",
	"[data-missing]",
	// jsdom answers these.
	'[aria-hidden="true"], [data-ending-style]',
	"li, tr, [role=row]",
	"section > [hidden]",
	"[hidden]:not(div)",
])("finds the element that jsdom finds for %s", (selectors) => {
	const expected = answers(selectors);
	restore = withAttributeClosest();

	expect(installed()).not.toBe(jsdomClosest);
	const found = answers(selectors);
	expect(found).toHaveLength(expected.length);
	expect(found.every((element, index) => element === expected[index])).toBe(true);
});

it("refuses a selector that jsdom refuses", () => {
	restore = withAttributeClosest();
	expect(() => document.body.closest("[hidden],,")).toThrow(/selector/iu);
});

it("puts jsdom's own function back", () => {
	restore = withAttributeClosest();
	restore();
	expect(installed()).toBe(jsdomClosest);
});
