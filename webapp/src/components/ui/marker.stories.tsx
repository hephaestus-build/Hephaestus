import { PaperclipIcon } from "lucide-react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Marker, MarkerContent, MarkerIcon } from "@/components/ui/marker";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Marker,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
});

export const DeliveryStatus = meta.story({
	args: {
		role: "status",
		"aria-label": "Message delivery",
		variant: "default",
		children: (
			<>
				<MarkerIcon>
					<PaperclipIcon role="img" aria-label="Attachment" />
				</MarkerIcon>
				<MarkerContent>Sent with an attachment</MarkerContent>
			</>
		),
	},
	play: async ({ canvas }) => {
		const status = canvas.getByRole("status", { name: "Message delivery" });
		await expect(status).toHaveAttribute("data-variant", "default");
		await expect(status).toHaveTextContent("Sent with an attachment");
		await expect(within(status).queryByRole("img")).toBeNull();
		await expectNoPageOverflow();
	},
});

export const DaySeparator = meta.story({
	args: {
		variant: "separator",
		render: ({ children, ...props }) => <h2 {...props}>{children}</h2>,
		children: <MarkerContent>Monday, 23 November</MarkerContent>,
	},
	play: async ({ canvas }) => {
		const day = canvas.getByRole("heading", { name: "Monday, 23 November", level: 2 });
		await expect(day).toHaveAttribute("data-variant", "separator");
		await expect(day).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const AttachmentLink = meta.story({
	args: {
		variant: "border",
		role: "group",
		"aria-label": "Attached page",
		children: (
			<MarkerContent>
				Sent with the page <a href="#review-guide">Review guide</a>
			</MarkerContent>
		),
	},
	render: (args) => (
		<>
			<Marker {...args} />
			<h2 id="review-guide">Review guide</h2>
		</>
	),
	play: async ({ canvas, userEvent }) => {
		const marker = canvas.getByRole("group", { name: "Attached page" });
		const link = within(marker).getByRole("link", { name: "Review guide" });
		await expect(marker).toHaveAttribute("data-variant", "border");
		await expect(marker).toHaveTextContent("Sent with the page Review guide");
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expectNoPageOverflow();
	},
});
