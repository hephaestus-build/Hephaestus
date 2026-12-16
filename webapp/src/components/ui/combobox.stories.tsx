import { useState } from "react";
import { fn, expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import {
	Combobox,
	ComboboxTrigger,
	ComboboxIcon,
	ComboboxContent,
	ComboboxSearchInput,
	ComboboxList,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxEmpty,
	ComboboxSeparator,
} from "@/components/ui/combobox";
import { expectNoPageOverflow } from "@/stories/reflow";

const teams = ["Design", "Web app", "Developer experience and accessibility"];
function Teams({
	multiple = false,
	disabled = false,
	small = false,
}: {
	multiple?: boolean;
	disabled?: boolean;
	small?: boolean;
}) {
	const [selected, setSelected] = useState<string[]>([]);
	const selection = multiple
		? { multiple: true as const, value: selected, onValueChange: setSelected }
		: {
				multiple: false as const,
				value: selected[0] ?? null,
				onValueChange: (team: string | null) => setSelected(team === null ? [] : [team]),
			};
	return (
		<Combobox items={teams} itemToStringLabel={(team) => team} disabled={disabled} {...selection}>
			<ComboboxTrigger size={small ? "sm" : "default"} className="max-w-full">
				<span className="truncate">{selected.join(", ") || "Choose a team"}</span>
				<ComboboxIcon>⌄</ComboboxIcon>
			</ComboboxTrigger>
			<ComboboxContent aria-label="Teams" className="w-64">
				<ComboboxSearchInput aria-label="Search teams" placeholder="Search teams…" />
				<ComboboxEmpty>No teams found.</ComboboxEmpty>
				<ComboboxList aria-label="Teams">
					{(team: string) => (
						<ComboboxItem key={team} value={team}>
							<span className="truncate">{team}</span>
							<ComboboxItemIndicator />
						</ComboboxItem>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	);
}
const meta = preview.meta({
	component: Combobox,
	subcomponents: {
		ComboboxTrigger,
		ComboboxIcon,
		ComboboxContent,
		ComboboxSearchInput,
		ComboboxList,
		ComboboxItem,
		ComboboxItemIndicator,
		ComboboxEmpty,
		ComboboxSeparator,
	},
	tags: ["autodocs"],
	args: {
		items: teams,
		itemToStringLabel: String,
		value: null,
		onValueChange: fn(),
		multiple: false,
	},
	render: () => <Teams />,
});
const search = async () => screen.findByRole("combobox", { name: "Search teams" });
/** Opening the picker focuses the named search field. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose a team" }));
		const input = await search();
		await waitFor(async () => expect(input).toHaveFocus());
		// The search field lives inside the popup. Escape returns focus to the trigger, not the field.
		const list = screen.getByRole("listbox", { name: "Teams" });
		await expect(input).toHaveAttribute("aria-expanded", "true");
		await expect(input).toHaveAttribute("aria-controls", list.id);
		await expect(screen.getByRole("option", { name: "Design" })).toBeVisible();
	},
});
/** Filter the list and choose a team with Enter. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await userEvent.type(await search(), "Design");
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(await canvas.findByRole("button", { name: "Design" })).toHaveFocus();
	},
});
/** Escape restores focus and the next search starts empty. */
export const Small = meta.story({
	render: () => <Teams small />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Choose a team" });
		await userEvent.click(trigger);
		await userEvent.type(await search(), "web{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await userEvent.click(trigger);
		await expect(await search()).toHaveValue("");
	},
});
/** Both choices appear on the button. */
export const Multiple = meta.story({
	render: () => <Teams multiple />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose a team" }));
		for (const name of ["Design", "Web app"]) {
			await userEvent.click(await screen.findByRole("option", { name }));
		}
		await expect(canvas.getByRole("button", { name: "Design, Web app" })).toBeVisible();
	},
});
/** A disabled picker cannot open. */
export const Disabled = meta.story({
	render: () => <Teams disabled />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Choose a team" })).toBeDisabled();
	},
});
/** An unmatched query shows a message instead of options. */
export const Empty = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose a team" }));
		await userEvent.type(await search(), "xyz");
		await expect(await screen.findByText("No teams found.")).toBeVisible();
		await expect(screen.queryByRole("option")).toBeNull();
	},
});
/** The full team name stays accessible at 320 px. */
export const LongName = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose a team" }));
		await expect(await screen.findByRole("option", { name: teams[2] })).toBeVisible();
		await expectNoPageOverflow();
	},
});
/** The open list uses the dark theme. */
export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
