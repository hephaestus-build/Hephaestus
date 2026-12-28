import { InboxIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	EmptyMedia,
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyTitle,
} from "@/components/ui/empty";
import { expectControlOnScreen, expectNoPageOverflow } from "@/stories/reflow";

const browse = fn();

const meta = preview.meta({
	component: Empty,
	subcomponents: { EmptyContent, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle },
	argTypes: { variant: { control: "inline-radio", options: ["plain", "outlined"] } },

	globals: { viewport: { value: "reflow" } },
});

export const WithAction = meta.story({
	args: { variant: "outlined" },
	render: (args) => {
		const titleId = "empty-title";
		const descriptionId = "empty-description";
		return (
			<Empty {...args} role="group" aria-labelledby={titleId} aria-describedby={descriptionId}>
				<EmptyHeader>
					<EmptyTitle id={titleId}>No saved practices</EmptyTitle>
					<EmptyDescription id={descriptionId}>
						Explore the practice catalog to find a practice to save.
					</EmptyDescription>
				</EmptyHeader>
				<EmptyContent>
					<Button onClick={browse}>Browse practices</Button>
				</EmptyContent>
			</Empty>
		);
	},
	play: async ({ canvas, userEvent }) => {
		const empty = canvas.getByRole("group", { name: "No saved practices" });
		const action = within(empty).getByRole("button", { name: "Browse practices" });
		await expect(empty).toHaveAccessibleDescription(
			"Explore the practice catalog to find a practice to save.",
		);
		await expect(empty).toHaveAttribute("data-variant", "outlined");
		await userEvent.tab();
		await expect(action).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(browse).toHaveBeenCalledTimes(1);
		await expectControlOnScreen(action);
		await expectNoPageOverflow();
	},
});

/** A valid empty result inside an existing panel needs no second outline. */
export const DarkMode = meta.story({
	globals: { theme: "dark" },
	render: (args) => (
		<Empty {...args}>
			<EmptyHeader>
				<EmptyMedia variant="icon">
					<InboxIcon aria-hidden />
				</EmptyMedia>
				<EmptyTitle>No unread messages</EmptyTitle>
				<EmptyDescription>New replies will appear here.</EmptyDescription>
			</EmptyHeader>
		</Empty>
	),
});
