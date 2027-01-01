import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { DesignLink } from "./DesignLink";

const meta = preview.meta({
	component: DesignLink,
	args: {
		href: "https://www.figma.com/design/abc123/Payment?node-id=6-7",
		children: "Payment form",
		pending: false,
		unavailable: false,
		onOpen: fn(),
	},
});

export const FrameInPullRequest = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Payment form" }));
		await expect(args.onOpen).toHaveBeenCalledOnce();
	},
});
export const Opening = meta.story({
	args: { pending: true },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("link"));
		await expect(canvas.getByRole("status")).toHaveTextContent("Opening design");
		await expect(args.onOpen).not.toHaveBeenCalled();
	},
});
export const Unavailable = meta.story({
	args: { unavailable: true },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("link", { name: /Open in Figma/u })).toHaveAttribute(
			"href",
			args.href,
		);
	},
});
