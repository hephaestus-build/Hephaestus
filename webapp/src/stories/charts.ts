import { expect, waitFor } from "storybook/test";

/**
 * Scrolls to each chart under `root` and waits until it has drawn, because a chart draws only when
 * it comes into view. Returns the charts in order.
 */
export async function drawnCharts(root: Element): Promise<Element[]> {
	const places = [...root.querySelectorAll("[data-slot=plot]")];
	for (const place of places) {
		place.scrollIntoView({ block: "nearest" });
		// The first one also loads the chart library.
		await waitFor(
			async () => expect(place.querySelector("svg.recharts-surface")).toBeInTheDocument(),
			{ timeout: 5000 },
		);
	}
	return places;
}

/** The names of the blocks of a trend under `root`, in the order of the page. */
export function trendBlocks(root: Element) {
	return [...root.querySelectorAll("figure")].map((block) => block.querySelector("p")?.textContent);
}

/** The titles of the tiles of the activity under `root`, in the order of the page. */
export function activityTiles(root: Element) {
	return Array.from(
		root.querySelectorAll("ul[data-stale] [data-slot=card-title]"),
		(title) => title.textContent,
	);
}

/** The tile with this title under `root`. */
export function activityTile(root: Element, title: string) {
	const tile = [...root.querySelectorAll<HTMLElement>("ul[data-stale] > li")].find(
		(item) => item.querySelector("[data-slot=card-title]")?.textContent === title,
	);
	if (tile === undefined) {
		throw new Error(`No tile ${title}`);
	}
	return tile;
}
