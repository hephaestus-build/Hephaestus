import { checkDirection, checkServer, mount } from "@ui-sdk/core/testing";
import { describe, expect, it, onTestFinished, vi } from "vitest";

import { visualGrid } from "./visual-grid";

const ITEMS = [
	{ value: "GitBranch", label: "Git branch" },
	{ value: "Rocket", label: "Rocket" },
	{ value: "GitMerge", label: "Git merge" },
];

const GRID = `<root aria-label="Icon">
	<search aria-label="Search icons"></search>
	<items>
		<item value="GitBranch">Git branch</item>
		<item value="Rocket">Rocket</item>
		<item value="GitMerge">Git merge</item>
	</items>
</root>`;

function mountGrid(markup = GRID) {
	const onValueChange = vi.fn<(value: string) => void>();
	const grid = mount(visualGrid, { items: ITEMS, value: "Rocket", onValueChange }, markup);
	onTestFinished(() => grid.unmount());
	const chosen = () => onValueChange.mock.calls.map(([value]) => value);
	return { grid, chosen };
}

describe("visualGrid", () => {
	it("gives the server's HTML one Tab stop, on the chosen item", () => {
		const html = checkServer(visualGrid, { items: ITEMS, value: "Rocket" }, GRID);
		const page = new DOMParser().parseFromString(html, "text/html");
		const stops = [...page.querySelectorAll('[tabindex="0"]')];
		expect(stops.map((stop) => stop.textContent)).toStrictEqual(["Rocket"]);
		expect(stops[0]?.getAttribute("aria-pressed")).toBe("true");
	});

	it("mirrors Left and Right in right-to-left text", async () => {
		// `mount` stacks items in a column unless their parent says that they sit in a row.
		const check = checkDirection(
			visualGrid,
			{ items: ITEMS, value: "Rocket" },
			`<root aria-label="Icon"><items data-orientation="horizontal">
				<item value="GitBranch">Git branch</item>
				<item value="Rocket">Rocket</item>
				<item value="GitMerge">Git merge</item>
			</items></root>`,
		);
		await expect(check).resolves.toBeUndefined();
	});

	it("puts the name that matches best first, whatever its place in the grid", () => {
		const items = [{ value: "Digit", label: "Digit" }, ...ITEMS];
		const grid = mount(visualGrid, { items, value: "Rocket" }, GRID);
		onTestFinished(() => grid.unmount());
		grid.api.search("git");
		expect(grid.state.found.map(({ value }) => value)).toStrictEqual([
			"GitMerge",
			"GitBranch",
			"Digit",
		]);
	});

	it("says how many items match a search", async () => {
		const { grid } = mountGrid();
		grid.part("search")?.focus();
		await grid.type("git merge");
		await grid.settle();
		expect(grid.announced).toContain("1 match");

		await grid.type("zzz");
		await grid.settle();
		expect(grid.state.found).toStrictEqual([]);
		expect(grid.announced).toContain("No matches");
	});

	it("chooses the best match on Enter in the search, and nothing without a search", async () => {
		const { grid, chosen } = mountGrid();
		grid.part("search")?.focus();
		await grid.keys("Enter");
		expect(chosen()).toStrictEqual([]);

		await grid.type("merge");
		await grid.keys("Enter");
		expect(chosen()).toStrictEqual(["GitMerge"]);
	});

	it("moves to the first match on Arrow Down, and chooses only on Space or Enter", async () => {
		const { grid, chosen } = mountGrid();
		grid.part("search")?.focus();
		await grid.keys("ArrowDown");
		expect(document.activeElement).toBe(grid.part("item", "GitBranch"));
		await grid.keys("End");
		expect(document.activeElement).toBe(grid.part("item", "GitMerge"));
		expect(chosen()).toStrictEqual([]);

		await grid.keys("Space");
		expect(chosen()).toStrictEqual(["GitMerge"]);
	});
});
