import { checkPattern } from "@ui-sdk/core/testing";
import { Redo2Icon, Undo2Icon } from "lucide-react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Toolbar,
	ToolbarButton,
	ToolbarLink,
	ToolbarGroup,
	ToolbarSeparator,
	ToolbarInput,
} from "@/components/ui/toolbar";
import { expectNoPageOverflow } from "@/stories/reflow";

const undo = fn();
const redo = fn();
const meta = preview.meta({
	component: Toolbar,
	subcomponents: { ToolbarLink, ToolbarButton, ToolbarGroup, ToolbarSeparator, ToolbarInput },
	argTypes: { orientation: { control: "inline-radio", options: ["horizontal", "vertical"] } },
	args: { orientation: "horizontal", loop: true, disabled: false, "aria-label": "Draft tools" },
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded" },
	render: (args) => (
		<Toolbar {...args}>
			<ToolbarButton aria-label="Undo" onClick={undo}>
				<Undo2Icon aria-hidden />
			</ToolbarButton>
			<ToolbarButton aria-label="Redo" onClick={redo}>
				<Redo2Icon aria-hidden />
			</ToolbarButton>
			<ToolbarSeparator />
			<ToolbarButton>Preview</ToolbarButton>
		</Toolbar>
	),
});

/** The entire toolbar contributes one tab stop. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await checkPattern(canvas.getByRole("toolbar", { name: "Draft tools" }), "toolbar");
		await expectNoPageOverflow();
	},
});

export const Vertical = meta.story({
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(canvas.getByRole("button", { name: "Redo" })).toHaveFocus();
		await expect(redo).toHaveBeenCalledOnce();
		await expect(undo).not.toHaveBeenCalled();
	},
});

/** A disabled command explains what is unavailable without breaking arrow navigation. */
export const Disabled = meta.story({
	render: (args) => (
		<Toolbar {...args}>
			<ToolbarButton>Write</ToolbarButton>
			<ToolbarGroup aria-label="History" disabled>
				<ToolbarButton onClick={undo}>Undo</ToolbarButton>
				<ToolbarButton onClick={redo}>Redo</ToolbarButton>
			</ToolbarGroup>
		</Toolbar>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}{Enter}");
		const action = canvas.getByRole("button", { name: "Undo" });
		await expect(action).toHaveFocus();
		await expect(action).toHaveAttribute("aria-disabled", "true");
		await expect(undo).not.toHaveBeenCalled();
	},
});

/** Arrow keys edit the field once focus reaches it. */
export const WithField = meta.story({
	render: (args) => (
		<Toolbar {...args}>
			<ToolbarButton>Find</ToolbarButton>
			<ToolbarSeparator />
			<ToolbarInput aria-label="Find text" defaultValue="draft" />
		</Toolbar>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}{End}{ArrowLeft}!");
		const field = canvas.getByRole("textbox", { name: "Find text" });
		await expect(field).toHaveFocus();
		await expect(field).toHaveValue("draf!t");
	},
});
export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

/** A chart can use real links with one Tab stop and a focus ring on the active date. */
export const LinkedDates = meta.story({
	render: () => (
		<Toolbar variant="bare" aria-label="Reviews by day">
			<ToolbarLink href="#monday">Monday</ToolbarLink>
			<ToolbarLink href="#tuesday">Tuesday</ToolbarLink>
		</Toolbar>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("link", { name: "Monday" })).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("link", { name: "Tuesday" })).toHaveFocus();
	},
});
