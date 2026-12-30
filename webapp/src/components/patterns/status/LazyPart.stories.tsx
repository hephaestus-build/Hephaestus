import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { lazyComponent } from "@/lib/lazy-component";
import { pending } from "@/test/async";

import { LazyPart } from "./LazyPart";

function List() {
	return <p>Bob reviewed web#18</p>;
}

const list = lazyComponent<object>(async () => List);

/** A part whose code never arrives. */
const neverLoads = lazyComponent<object>(async () => pending<() => null>());

/** A part whose code is gone, as after a deploy removed the file that an open tab asks for. */
const gone = lazyComponent<object>(async () => {
	throw new TypeError("Failed to fetch dynamically imported module: /assets/ActivityWorkLog.js");
});

const meta = preview.meta({
	component: LazyPart,
	parameters: { layout: "padded" },
	args: {
		part: list,
		partProps: {},
		what: "activity",
		fallback: (
			<LoadingRegion label="Loading activity…">
				<Skeleton className="h-14 w-full" />
			</LoadingRegion>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Bob reviewed web#18")).toBeVisible();
	},
});

/** The fallback holds the place of the part. */
export const Loading = meta.story({
	args: { part: neverLoads },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading activity…");
	},
});

/** The code cannot load: the place says what is missing and offers the reload that brings it. */
export const Unavailable = meta.story({
	args: { part: gone },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("alert")).toHaveTextContent("We could not load activity");
		await expect(canvas.getByRole("button", { name: "Reload page" })).toBeVisible();
	},
});
