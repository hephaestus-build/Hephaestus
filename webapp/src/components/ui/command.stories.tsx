import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import {
	Command,
	CommandDialog,
	CommandInput,
	CommandList,
	CommandEmpty,
	CommandGroup,
	CommandGroupLabel,
	CommandSeparator,
	CommandItem,
	CommandItemIcon,
	CommandItemText,
	CommandShortcut,
} from "@/components/ui/command";
import { expectDismissed } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

function Pages(props: React.ComponentProps<typeof Command>) {
	return (
		<Command {...props}>
			<CommandInput aria-label="Search pages" placeholder="Search pages…" />
			<CommandEmpty>No pages found.</CommandEmpty>
			<CommandList aria-label="Pages">
				<CommandGroup>
					<CommandGroupLabel>Workspace</CommandGroupLabel>
					<CommandItem value="activity" label="Activity">
						<CommandItemText>Activity</CommandItemText>
					</CommandItem>
					<CommandItem value="settings" label="Settings" disabled>
						<CommandItemText>Settings</CommandItemText>
					</CommandItem>
					<CommandItem value="profile" label="Practice profile">
						<CommandItemText>Practice profile</CommandItemText>
					</CommandItem>
				</CommandGroup>
			</CommandList>
		</Command>
	);
}
const meta = preview.meta({
	component: Command,
	subcomponents: {
		CommandDialog,
		CommandInput,
		CommandList,
		CommandEmpty,
		CommandGroup,
		CommandGroupLabel,
		CommandSeparator,
		CommandItem,
		CommandItemIcon,
		CommandItemText,
		CommandShortcut,
	},
	tags: ["autodocs"],
	args: { onAction: fn() },
	render: (args) => <Pages {...args} />,
});
/** ArrowDown skips Settings while disabled and wraps to the first command. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const input = canvas.getByRole("combobox", { name: "Search pages" });
		await userEvent.click(input);
		// This list stays on the page. The SDK combobox check expects Escape to close a popup.
		const list = canvas.getByRole("listbox");
		await expect(input).toHaveAttribute("aria-controls", list.id);
		for (const name of ["Practice profile", "Activity"]) {
			await userEvent.keyboard("{ArrowDown}");
			await expect(input).toHaveAttribute(
				"aria-activedescendant",
				canvas.getByRole("option", { name }).id,
			);
		}
		await expect(input).toHaveFocus();
	},
});
/** Enter runs the command that matches the search. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("combobox", { name: "Search pages" }), "profile");
		await expect(await canvas.findByRole("option", { name: "Practice profile" })).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(args.onAction).toHaveBeenCalledTimes(1);
		await expect(args.onAction).toHaveBeenCalledWith("profile", expect.anything());
	},
});
/** An unavailable command cannot run. */
export const Disabled = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("option", { name: "Settings" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.type(canvas.getByRole("combobox", { name: "Search pages" }), "settings{Enter}");
		await expect(args.onAction).not.toHaveBeenCalled();
	},
});
/** Clearing an unmatched search restores the commands. */
export const Empty = meta.story({
	play: async ({ canvas, userEvent }) => {
		const input = canvas.getByRole("combobox", { name: "Search pages" });
		await userEvent.type(input, "xyz");
		await expect(await canvas.findByText("No pages found.")).toBeVisible();
		await userEvent.clear(input);
		await expect(await canvas.findByRole("option", { name: "Activity" })).toBeVisible();
	},
});
/** Escape closes a palette in a dialog. */
export const Dialog = meta.story({
	render: (args) => (
		<CommandDialog defaultOpen title="Find a page" description="Type a page name and press Enter.">
			<Pages {...args} />
		</CommandDialog>
	),
	play: async ({ userEvent }) => {
		await screen.findByRole("dialog", { name: "Find a page" });
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
	},
});
/** The palette fits a narrow screen. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
/** Highlighted commands remain distinct in dark mode. */
export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
