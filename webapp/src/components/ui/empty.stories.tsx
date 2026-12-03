import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyTitle,
} from "@/components/ui/empty";
import { expectControlOnScreen, expectNoPageOverflow } from "@/stories/reflow";

/** Use the plain variant inside a card or panel that already draws a boundary. */
const meta = preview.meta({
	component: Empty,
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
});

export const WithAction = meta.story({
	args: { variant: "outlined", onClick: fn() },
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
					<Button>Browse practices</Button>
				</EmptyContent>
			</Empty>
		);
	},
	play: async ({ args, canvas, userEvent }) => {
		const empty = canvas.getByRole("group", { name: "No saved practices" });
		const action = within(empty).getByRole("button", { name: "Browse practices" });
		await expect(empty).toHaveAccessibleDescription(
			"Explore the practice catalog to find a practice to save.",
		);
		await expect(empty).toHaveAttribute("data-variant", "outlined");
		await userEvent.tab();
		await expect(action).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledTimes(1);
		await expectControlOnScreen(action);
		await expectNoPageOverflow();
	},
});
