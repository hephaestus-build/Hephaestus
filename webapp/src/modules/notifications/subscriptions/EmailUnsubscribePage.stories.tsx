import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { expectNoPageOverflow } from "@/stories/reflow";

import { EmailUnsubscribePage } from "./EmailUnsubscribePage";

const meta = preview.meta({
	component: EmailUnsubscribePage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	args: {
		back: <PageBack parent={HOME_BACK_PARENT} />,
		state: { status: "confirm", onConfirm: fn() },
	},
	argTypes: { back: { control: false } },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Unsubscribe" }));
		if ("onConfirm" in args.state) {
			await expect(args.state.onConfirm).toHaveBeenCalledTimes(1);
		}
	},
});
export const Pending = meta.story({ args: { state: { status: "pending", onConfirm: fn() } } });
export const Complete = meta.story({
	args: { state: { status: "complete" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Connection alerts are off" })).toBeVisible();
	},
});
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", onConfirm: fn() } },
});
export const InvalidLink = meta.story({
	args: { state: { status: "invalid" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(
			"This link no longer works",
		);
		await expect(canvas.getByRole("link", { name: "Back to Home" })).toBeVisible();
	},
});
export const NarrowDark = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: expectNoPageOverflow,
});
