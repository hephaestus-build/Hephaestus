import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { loads } from "./review-flow-fixtures";
import { ReviewFlow } from "./ReviewFlow";

const meta = preview.meta({
	component: ReviewFlow,
	decorators: [withStandardPage],
	args: { workspaceSlug: "orbit", queue: loads.healthy },
});
/** Hourly requests and completions use the same scale. Current stage counts sit beside them. */
export const KeepingUp = meta.story({
	play: async ({ canvas, userEvent }) => {
		const hours = within(canvas.getByRole("group", { name: "Reviews by hour" })).getAllByRole(
			"button",
		);
		await expect(hours).toHaveLength(6);
		await userEvent.tab();
		await expect(hours[0]).toHaveFocus();
		await expect(await screen.findByText("Open at end")).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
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
		await expect(canvas.getByText("Cancelled")).toBeVisible();
	},
});
export const Recovering = meta.story({ args: { queue: loads.wave } });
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
		await expect(canvas.getByRole("link", { name: "Choose a model" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/models"),
		);
	},
});
