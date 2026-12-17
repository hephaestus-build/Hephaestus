import { useState } from "react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { themeColor } from "@/stories/theme-color";
import { expectGenuinelyDisabled } from "@/test/controls";

import { GroupVisualPicker, type GroupVisualPickerProps } from "./GroupVisualPicker";

const meta = preview.meta({
	component: GroupVisualPicker,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	args: {
		name: "Code quality",
		onChange: fn(),
	},
	render: (args) => (
		<StatefulPatch initial={{ icon: args.icon, color: args.color }}>
			{(visual, patch) => (
				<GroupVisualPicker
					{...args}
					{...visual}
					onChange={(next) => {
						args.onChange(next);
						patch(next);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);

		const colors = within(await screen.findByRole("group", { name: "Color" }));
		const icons = within(screen.getByRole("group", { name: "Icon" }));
		const amber = colors.getByRole("button", { name: "amber" });
		await expect(amber).not.toHaveAttribute("data-pressed");
		await expect(getComputedStyle(amber).backgroundColor).toBe(themeColor(amber, "group-amber"));
		await userEvent.click(amber);
		await expect(args.onChange).toHaveBeenNthCalledWith(1, { color: "amber" });
		await expect(amber).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(amber).toHaveAttribute("data-pressed");
		await expect(args.onChange).toHaveBeenCalledOnce();

		await userEvent.keyboard("{ArrowRight}{ArrowRight}{ArrowRight}{ArrowRight}");
		const emerald = colors.getByRole("button", { name: "emerald" });
		await expect(emerald).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(colors.getByRole("button", { name: "teal" })).toHaveFocus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(emerald).toHaveFocus();
		await expect(amber).toHaveAttribute("data-pressed");
		await expect(args.onChange).toHaveBeenCalledOnce();

		await userEvent.keyboard("{Enter}");
		await expect(emerald).toHaveAttribute("aria-pressed", "true");
		await expect(amber).toHaveAttribute("aria-pressed", "false");
		await expect(args.onChange).toHaveBeenNthCalledWith(2, { color: "emerald" });

		const gitBranch = icons.getByRole("button", { name: "Git branch" });
		await userEvent.click(gitBranch);
		await expect(args.onChange).toHaveBeenNthCalledWith(3, { icon: "GitBranch" });
		await expect(gitBranch).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(gitBranch).toHaveAttribute("data-pressed");
		await expect(args.onChange).toHaveBeenCalledTimes(3);
		await userEvent.keyboard("{ArrowRight}");
		const gitMerge = icons.getByRole("button", { name: "Git merge" });
		await expect(gitMerge).toHaveFocus();
		await expect(gitBranch).toHaveAttribute("data-pressed");
		await expect(args.onChange).toHaveBeenCalledTimes(3);
		await userEvent.keyboard(" ");
		await expect(gitMerge).toHaveAttribute("aria-pressed", "true");
		await expect(gitBranch).toHaveAttribute("aria-pressed", "false");
		await expect(args.onChange).toHaveBeenNthCalledWith(4, { icon: "GitMerge" });
	},
});

export const ColorsInDarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });

function DisableWhileOpen(props: GroupVisualPickerProps) {
	const [disabled, setDisabled] = useState(false);
	return (
		<div className="flex items-center gap-2">
			<GroupVisualPicker {...props} disabled={disabled} />
			<Button type="button" variant="outline" onClick={() => setDisabled(true)}>
				Disable picker
			</Button>
		</div>
	);
}

export const DisabledWhileOpen = meta.story({
	render: (args) => <DisableWhileOpen {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		await userEvent.click(await screen.findByRole("button", { name: "amber" }));
		await expect(args.onChange).toHaveBeenCalledTimes(1);
		await userEvent.click(canvas.getByRole("button", { name: "Disable picker" }));

		await expectGenuinelyDisabled(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		await expect(screen.queryByRole("textbox", { name: "Search icons" })).not.toBeInTheDocument();
		// Counted, not merely absent: nothing in this play could reach a swatch, so a bare
		// "never called" would pass even if disabling did nothing.
		await expect(args.onChange).toHaveBeenCalledTimes(1);
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		// The seven-column icon grid is the only thing here that can outgrow 320px, and it is
		// portalled, so the assertion has to look at the document rather than the canvas.
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		await screen.findByRole("textbox", { name: "Search icons" });
		await expectNoOverflowingElement(document.body);
	},
});
