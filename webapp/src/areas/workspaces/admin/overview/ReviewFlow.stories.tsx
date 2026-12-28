import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { loads } from "./review-flow-fixtures";
import { ReviewFlow } from "./ReviewFlow";

const meta = preview.meta({
	component: ReviewFlow,
	decorators: [withStandardPage],
	args: { workspaceSlug: "orbit", queue: loads.healthy },
});
/** A healthy queue links directly to the running and waiting reviews. */
export const KeepingUp = meta.story({});
/** A cancelled review leaves the open count without adding to completed work. */
export const Cancellation = meta.story({
	args: {
		queue: {
			...loads.healthy,
			profile: {
				...loads.healthy.profile,
				flow: {
					...loads.healthy.profile.flow,
					pace: loads.healthy.profile.flow.pace.map((hour, i) =>
						i === 0 ? { ...hour, finished: hour.finished - 1, other: 1 } : hour,
					),
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 cancelled")).toBeVisible();
	},
});
export const Recovering = meta.story({
	args: { queue: loads.wave },
	play: async ({ canvas, userEvent }) => {
		const hours = canvas.getAllByRole("button", { name: /open reviews/u });
		await expect(hours).toHaveLength(6);
		hours[0]?.focus();
		await expect(await screen.findByText("Open at end")).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
export const Draining = meta.story({ args: { queue: loads.draining } });
export const Stalled = meta.story({
	args: { queue: loads.stalled },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reviews finished in two hours")).toBeVisible();
	},
});
export const RepeatedTimeouts = meta.story({ args: { queue: loads.pileup } });
export const NoModel = meta.story({
	args: { queue: loads.noModel },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Held changes by hour" })).toBeVisible();
		await expect(canvas.getByText("132 from the last 6 hours")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose a model" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/models"),
		);
	},
});
