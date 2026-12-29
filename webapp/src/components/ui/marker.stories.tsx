import { ArrowUpRightIcon, FileTextIcon, PaperclipIcon } from "lucide-react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Marker, MarkerContent, MarkerIcon } from "@/components/ui/marker";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Marker,
	subcomponents: { MarkerIcon, MarkerContent },
	parameters: { layout: "padded", controls: { include: ["variant"] } },
	argTypes: { variant: { control: "inline-radio", options: ["default", "separator", "border"] } },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
	globals: { viewport: { value: "reflow" } },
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

/** The file name and its icons form one keyboard target. */
export const AttachmentLink = meta.story({
	args: {
		variant: "default",
		render: <a href="./?path=/docs/design-system-foundations--docs" target="_top" />,
		children: (
			<>
				<MarkerIcon>
					<FileTextIcon />
				</MarkerIcon>
				<MarkerContent>Design system foundations</MarkerContent>
				<MarkerIcon>
					<ArrowUpRightIcon />
				</MarkerIcon>
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "Design system foundations" });
		await expect(link).toHaveAttribute("href", "./?path=/docs/design-system-foundations--docs");
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...AttachmentLink.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
