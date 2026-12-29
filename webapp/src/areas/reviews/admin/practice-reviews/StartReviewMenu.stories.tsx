import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { StartReviewMenu } from "./StartReviewMenu";

const meta = preview.meta({
	component: StartReviewMenu,
	args: {
		onWork: fn(),
		onScan: fn(),
		pastWork: <a href="/w/orbit/reviews/settings?section=past-work" />,
	},
});
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Start a review" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Choose a work item/u }));
		await expect(args.onWork).toHaveBeenCalledOnce();
	},
});
export const WithoutRepositories = meta.story({
	args: { onScan: undefined },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Start a review" }));
		await expect(await screen.findByRole("menuitem", { name: /^Review past work/u })).toBeVisible();
		await expect(screen.queryByRole("menuitem", { name: /^Scan a repository/u })).toBeNull();
	},
});
