import { checkPattern } from "@ui-sdk/core/testing";
import { useState } from "react";
import { fn, expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { expectNoPageOverflow } from "@/stories/reflow";

const repositories = ["Web app", "Server", "Extension"];
function Repositories({
	disabled = false,
	items = repositories,
}: {
	disabled?: boolean;
	items?: string[];
}) {
	const [selected, setSelected] = useState<string[]>([]);
	return (
		<div className="max-w-80">
			<Listbox
				aria-label="Repositories"
				value={selected}
				onValueChange={setSelected}
				disabled={disabled}
			>
				{items.map((name) => (
					<ListboxItem key={name} value={name}>
						<span className="min-w-0 truncate">{name}</span>
						{selected.includes(name) && <span aria-hidden>✓</span>}
					</ListboxItem>
				))}
			</Listbox>
			{items.length === 0 && <p>No repositories match your search.</p>}
		</div>
	);
}
const meta = preview.meta({
	component: Listbox,
	subcomponents: { ListboxItem },
	tags: ["autodocs"],
	args: { "aria-label": "Repositories", value: [], onValueChange: fn() },
	render: () => <Repositories />,
});
/** The named list allows more than one selection. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = canvas.getByRole("listbox", { name: "Repositories" });
		await expect(list).toHaveAttribute("aria-multiselectable", "true");
		await checkPattern(list, "listbox");
	},
});
/** Space toggles a choice without clearing the previous one. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{Home} {ArrowDown} ");
		const web = canvas.getByRole("option", { name: "Web app" });
		const server = canvas.getByRole("option", { name: "Server" });
		await expect(web).toHaveAttribute("aria-selected", "true");
		await expect(server).toHaveAttribute("aria-selected", "true");
		await userEvent.keyboard(" ");
		await expect(server).toHaveAttribute("aria-selected", "false");
		await expect(web).toHaveAttribute("aria-selected", "true");
	},
});
/** A disabled list advertises that choices cannot change. */
export const Disabled = meta.story({
	render: () => <Repositories disabled />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listbox", { name: "Repositories" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
/** The empty message is outside the list of options. */
export const Empty = meta.story({
	render: () => <Repositories items={[]} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("option")).toBeNull();
		await expect(canvas.getByText("No repositories match your search.")).toBeVisible();
	},
});
/** A clipped name remains available to screen readers. */
export const LongName = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<Repositories items={["Workspace administration and repository access settings"]} />
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("option", {
				name: "Workspace administration and repository access settings",
			}),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
/** The selection marks stay visible on dark surfaces. */
export const DarkMode = meta.story({
	...Keyboard.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/** A caller can use the SDK change details to refuse a selection. */
export const Canceled = meta.story({
	render: ({ onValueChange }) => (
		<Listbox
			aria-label="Repositories"
			value={[]}
			onValueChange={(next, details) => {
				details.cancel();
				onValueChange(next, details);
			}}
		>
			<ListboxItem value="server">Server</ListboxItem>
		</Listbox>
	),
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(args.onValueChange).toHaveBeenCalledWith(
			["server"],
			expect.objectContaining({ reason: "item-press", canceled: true }),
		);
		await expect(canvas.getByRole("option", { name: "Server", selected: false })).toBeVisible();
	},
});
