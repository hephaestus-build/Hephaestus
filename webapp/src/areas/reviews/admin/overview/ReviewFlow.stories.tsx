import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { loads } from "./review-flow-fixtures";
import { ReviewFlow } from "./ReviewFlow";

const meta = preview.meta({
	component: ReviewFlow,
	decorators: [withStandardPage],
	args: { workspaceSlug: "orbit", queue: loads.healthy },
});
export const KeepingUp = meta.story({
	args: { queue: loads.mixed },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews are keeping up")).toBeVisible();
	},
});

export const LongWait = meta.story({
	args: { queue: loads.delayed },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews are waiting longer than usual")).toBeVisible();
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
		await expect(canvas.getByText("1 canceled")).toBeVisible();
	},
});
export const Recovering = meta.story({
	args: { queue: loads.wave },
	play: async ({ canvas, userEvent }) => {
		const hours = within(canvas.getByRole("group", { name: "Reviews by hour" })).getAllByRole(
			"button",
		);
		await expect(hours).toHaveLength(6);
		hours[4]?.focus();
		await userEvent.tab();
		await expect(hours[5]).toHaveFocus();
		const tip = await screen.findByRole("tooltip");
		await expectSettledVisible(tip);
		await expect(tip).toHaveTextContent(/Requested46Finished65Open at end of hour48/u);
		await userEvent.keyboard("{Escape}");
	},
});
export const Draining = meta.story({ args: { queue: loads.draining } });
export const Stalled = meta.story({
	args: { queue: loads.stalled },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reviews finished in the last 2 hours")).toBeVisible();
		await expect(canvas.getByText("157 over the usual time")).toBeVisible();
		await expect(canvas.getByText("9 h 47 min")).toBeVisible();
	},
});
export const RepeatedTimeouts = meta.story({ args: { queue: loads.pileup } });
export const NoModel = meta.story({
	args: { queue: loads.noModel },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changes held")).toBeVisible();
		await expect(canvas.getByText("132")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose a model" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/models"),
		);
	},
});

export const MultipleHolds = meta.story({
	args: {
		queue: {
			...loads.noModel,
			profile: {
				...loads.noModel.profile,
				flow: {
					...loads.noModel.profile.flow,
					holds: [
						...loads.noModel.profile.flow.holds,
						{
							reason: "BUDGET",
							amount: 8,
							hourly: [1, 0, 0, 0, 0, 7],
							oldest: loads.noModel.profile.flow.pace[0]?.start ?? loads.noModel.asOf,
						},
					],
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		const hours = within(canvas.getByRole("group", { name: "Reviews by hour" })).getAllByRole(
			"button",
		);
		const last = hours.at(-1);
		if (!last) {
			throw new Error("Missing last hour");
		}
		await userEvent.hover(last);
		const tip = await screen.findByRole("tooltip");
		await expectSettledVisible(tip);
		await expect(tip).toHaveTextContent("Changes held43");
		await expect(tip).toHaveTextContent("No review model available36");
		await expect(tip).toHaveTextContent("Reviews need an AI budget7");
		await userEvent.unhover(last);
	},
});
