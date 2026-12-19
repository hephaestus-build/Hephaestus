import { checkPattern } from "@ui-sdk/core/testing";
import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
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
		const amber = colors.getByRole("button", { name: "Amber" });
		await expect(amber).not.toHaveAttribute("data-pressed");
		await expect(getComputedStyle(amber).backgroundColor).toBe(themeColor(amber, "group-amber"));
		await userEvent.click(amber);
		await expect(args.onChange).toHaveBeenNthCalledWith(1, { color: "amber" });
		await expect(amber).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(amber).toHaveAttribute("data-pressed");
		await expect(args.onChange).toHaveBeenCalledOnce();

		const gitBranch = icons.getByRole("button", { name: "Git branch" });
		await userEvent.click(gitBranch);
		await expect(args.onChange).toHaveBeenNthCalledWith(2, { icon: "GitBranch" });
		await expect(gitBranch).toHaveFocus();
		await expect(gitBranch).toHaveAttribute("aria-pressed", "true");
	},
});

/** The arrows follow the grid as it is drawn, and only Enter, Space or a click chooses. */
export const MovesThroughTheGrid = meta.story({
	args: { color: "amber" },
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const search = await screen.findByRole("searchbox", { name: "Search icons" });
		const colors = within(screen.getByRole("group", { name: "Color" }));
		const amber = colors.getByRole("button", { name: "Amber" });
		amber.focus();

		// Seven to a row: Down lands in the same column one row on, Right stops at the row's end.
		await userEvent.keyboard("{ArrowDown}");
		const sky = colors.getByRole("button", { name: "Sky" });
		await expect(sky).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}{ArrowRight}{ArrowRight}{ArrowRight}{ArrowRight}");
		await expect(colors.getByRole("button", { name: "Purple" })).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(colors.getByRole("button", { name: "Emerald" })).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(colors.getByRole("button", { name: "Red" })).toHaveFocus();
		await userEvent.keyboard("{End}");
		const stone = colors.getByRole("button", { name: "Stone" });
		await expect(stone).toHaveFocus();
		await expect(args.onChange).not.toHaveBeenCalled();
		await expect(amber).toHaveAttribute("aria-pressed", "true");

		// The grid is one Tab stop; the next Tab goes to the search.
		await userEvent.tab();
		await expect(search).toHaveFocus();
		await userEvent.tab({ shift: true });
		// Coming back lands on the chosen color, not on the last one the arrows reached.
		await expect(amber).toHaveFocus();

		await userEvent.keyboard("{End} ");
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith({ color: "stone" });
		await expect(stone).toHaveAttribute("aria-pressed", "true");
	},
});

/** The visible name follows the pointer and the focus, so a color is not told apart by its hue alone. */
export const NamesTheColor = meta.story({
	args: { color: "teal" },
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const dialog = within(await screen.findByRole("dialog", { name: "Icon and color" }));
		await expect(dialog.getByText("Teal")).toBeVisible();
		await userEvent.hover(dialog.getByRole("button", { name: "Rose" }));
		await expect(dialog.getByText("Rose")).toBeVisible();
	},
});

/** Typing ranks the icons; Enter in the search chooses the best match. */
export const SearchChoosesTheBestMatch = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const search = await screen.findByRole("searchbox", { name: "Search icons" });
		await userEvent.type(search, "git merge");
		const icons = within(screen.getByRole("group", { name: "Icon" }));
		const [best] = icons.getAllByRole("button");
		await expect(best).toHaveAccessibleName("Git merge");
		await expect(best).toHaveAttribute("data-highlighted");
		await userEvent.keyboard("{Enter}");
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith({ icon: "GitMerge" });
		await expect(search).toHaveFocus();

		await userEvent.keyboard("{ArrowDown}");
		await expect(best).toHaveFocus();
	},
});

export const NoIconMatches = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		await userEvent.type(await screen.findByRole("searchbox", { name: "Search icons" }), "zzzq");
		const icons = within(screen.getByRole("group", { name: "Icon" }));
		await expect(icons.getByText("No icons match “zzzq”.")).toBeVisible();
		await expect(icons.queryAllByRole("button")).toHaveLength(0);
	},
});

const submitted = fn();

function InAForm(props: GroupVisualPickerProps) {
	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				submitted();
			}}
		>
			<GroupVisualPicker {...props} />
		</form>
	);
}

/** The group editors put the picker in their form: Enter in its search chooses and never submits. */
export const EnterInAFormDoesNotSubmit = meta.story({
	render: (args) => <InAForm {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const search = await screen.findByRole("searchbox", { name: "Search icons" });
		search.focus();
		await userEvent.keyboard("{Enter}");
		await userEvent.type(search, "rocket{Enter}");
		await expect(args.onChange).toHaveBeenCalledOnce();
		await expect(args.onChange).toHaveBeenCalledWith({ icon: "Rocket" });
		await expect(submitted).not.toHaveBeenCalled();
	},
});

/** In right-to-left text the grid is mirrored, so Left goes on to the next color. */
export const RightToLeft = meta.story({
	args: { color: "amber" },
	render: (args) => (
		<div dir="rtl">
			<GroupVisualPicker {...args} />
		</div>
	),
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const colors = within(await screen.findByRole("group", { name: "Color" }));
		const amber = colors.getByRole("button", { name: "Amber" });
		await waitFor(async () => expect(amber).toHaveFocus());
		await userEvent.keyboard("{ArrowLeft}");
		await expect(colors.getByRole("button", { name: "Yellow" })).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}{ArrowRight}");
		await expect(colors.getByRole("button", { name: "Orange" })).toHaveFocus();
		await userEvent.keyboard("{ArrowLeft}{ArrowDown}");
		await expect(colors.getByRole("button", { name: "Sky" })).toHaveFocus();
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});

export const DialogPattern = meta.story({
	render: (args) => (
		<div className="flex items-center gap-2">
			<GroupVisualPicker {...args} />
			{/* Something to Tab to past the popup, as on any page that has one. */}
			<Button variant="outline">Save group</Button>
		</div>
	),
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		const dialog = await screen.findByRole("dialog", { name: "Icon and color" });
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await checkPattern(dialog, "dialog");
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
		await userEvent.click(await screen.findByRole("button", { name: "Amber" }));
		await expect(args.onChange).toHaveBeenCalledTimes(1);
		await userEvent.click(canvas.getByRole("button", { name: "Disable picker" }));

		await expectGenuinelyDisabled(
			canvas.getByRole("button", { name: "Edit the icon and color for Code quality" }),
		);
		await expect(screen.queryByRole("searchbox", { name: "Search icons" })).not.toBeInTheDocument();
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
		const search = await screen.findByRole("searchbox", { name: "Search icons" });
		await expectNoOverflowingElement(document.body);
		// iOS Safari zooms the page when a field with text under 16px takes the focus.
		await expect(Number.parseFloat(getComputedStyle(search).fontSize)).toBeGreaterThanOrEqual(16);
	},
});
