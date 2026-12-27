import { expect, fn, screen, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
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
	CommandStatus,
} from "@/components/ui/command";
import { expectDismissed } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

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
		CommandStatus,
	},

	argTypes: { filter: { control: "inline-radio", options: ["fuzzy", "contains", "startsWith"] } },
	args: { onAction: fn(), filter: "fuzzy", autoHighlight: true, loop: true },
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
/** The arrow keys outline a command. A pointer only fills it, because the cursor shows the place. */
export const KeyboardAndPointer = meta.story({
	play: async ({ canvas, userEvent }) => {
		const activity = canvas.getByRole("option", { name: "Activity" });
		const profile = canvas.getByRole("option", { name: "Practice profile" });
		await userEvent.click(canvas.getByRole("combobox", { name: "Search pages" }));
		await userEvent.keyboard("{ArrowDown}");
		await expect(profile).toHaveAttribute("data-highlighted");
		await expect(getComputedStyle(profile).outlineStyle).toBe("solid");
		await expect(getComputedStyle(profile).outlineColor).toBe(themeColor(profile, "ring", "color"));

		// UI SDK takes a move of more than 2 px as the pointer, so a list that scrolls under it does not count.
		await userEvent.pointer([
			{ target: activity, coords: { clientX: 10, clientY: 10 } },
			{ target: activity, coords: { clientX: 30, clientY: 10 } },
		]);
		await waitFor(async () => expect(activity).toHaveAttribute("data-highlighted"));
		await expect(getComputedStyle(activity).outlineStyle).toBe("none");
		await expect(getComputedStyle(activity).backgroundColor).toBe(themeColor(activity, "accent"));
	},
});
export const KeyboardAndPointerDark = meta.story({
	...KeyboardAndPointer.input,
	globals: { theme: "dark" },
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
	parameters: { docs: isolatedDocs },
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
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

function SearchResults(args: React.ComponentProps<typeof Command>) {
	return (
		<Command {...args}>
			<CommandInput aria-label="Find a repository" placeholder="Find a repository…" />
			<CommandStatus>
				{({ loading, count }) => {
					if (loading) {
						return "Searching repositories…";
					}
					if (args.status === "error") {
						return "We could not load repositories. Try again.";
					}
					return count === 1 ? "1 repository" : `${count} repositories`;
				}}
			</CommandStatus>
			<CommandList aria-label="Repositories" />
		</Command>
	);
}

/** A search in progress has no final result count or empty message. */
export const Loading = meta.story({
	parameters: { controls: { include: ["status"] } },
	argTypes: { status: { control: "inline-radio", options: ["idle", "loading", "error"] } },
	args: { status: "loading" },
	render: (args) => <SearchResults {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listbox")).toHaveAttribute("aria-busy", "true");
		await expect(canvas.getByText("Searching repositories…")).toHaveAttribute("role", "status");
	},
});

/** A failed request explains the failure and leaves the search field usable. */
export const ErrorState = meta.story({
	parameters: { controls: { include: ["status"] } },
	argTypes: { status: { control: "inline-radio", options: ["idle", "loading", "error"] } },
	name: "Error",
	args: { status: "error" },
	render: (args) => <SearchResults {...args} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/could not load repositories/u)).toHaveAttribute(
			"role",
			"status",
		);
		await expect(canvas.getByRole("listbox")).not.toHaveAttribute("aria-busy", "true");
		await userEvent.tab();
		await expect(canvas.getByRole("combobox", { name: "Find a repository" })).toHaveFocus();
	},
});
