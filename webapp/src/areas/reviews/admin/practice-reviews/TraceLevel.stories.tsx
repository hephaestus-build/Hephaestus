import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { wholeReview } from "./lineage-fixtures";
import { DEFAULT_TRACE_DISPLAY } from "./trace-display";
import { ALL_STEPS } from "./trace-filter";
import { TraceLevel } from "./TraceLevel";

const path = { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() };
const meta = preview.meta({
	component: TraceLevel,
	args: {
		path,
		title: "Review history",
		chain: { status: "ready", lineage: wholeReview },
		here: undefined,
		onOpen: fn(),
		display: DEFAULT_TRACE_DISPLAY,
		onDisplayChange: fn(),
		filter: ALL_STEPS,
		onFilterChange: fn(),
	},
	render: (args) => (
		<DetailDrawerStack stack={[{ kind: "trace", id: wholeReview.rootId }]} onClose={path.onClose}>
			{() => <TraceLevel {...args} />}
		</DetailDrawerStack>
	),
});

export const History = meta.story({
	play: async ({ args, userEvent }) => {
		const drawer = within(await screen.findByRole("dialog"));
		const [review] = drawer.getAllByRole("button", { name: /#\d+/u });
		if (review === undefined) {
			throw new Error("The trace has no review");
		}
		await userEvent.click(review);
		await expect(args.onOpen).toHaveBeenCalledWith(expect.objectContaining({ kind: "review" }));
	},
});
export const Loading = meta.story({ args: { chain: { status: "loading" } } });
export const Empty = meta.story({ args: { chain: { status: "none" } } });
export const Unavailable = meta.story({
	args: { chain: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
});
