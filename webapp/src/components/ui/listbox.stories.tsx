import { checkPattern } from "@ui-sdk/core/testing";
import { CheckIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { fn, expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { expectNoPageOverflow } from "@/stories/reflow";

const repositories = ["Web app", "Server", "Extension"];
function Repositories({
	value,
	onValueChange,
	names = repositories,
	...args
}: ComponentProps<typeof Listbox> & { names?: string[] }) {
	const [selected, setSelected] = useState(value);
	return (
		<div className="max-w-80">
			<Listbox
				{...args}
				value={selected}
				onValueChange={(next, details) => {
					onValueChange?.(next, details);
					if (!details.canceled) {
						setSelected(next);
					}
				}}
			>
				{names.map((name) => (
					<ListboxItem key={name} value={name}>
						<span className="min-w-0 truncate">{name}</span>
						{selected.includes(name) && <CheckIcon aria-hidden className="ms-auto" />}
					</ListboxItem>
				))}
			</Listbox>
			{names.length === 0 && <p>No repositories match your search.</p>}
		</div>
	);
}
const meta = preview.meta({
	component: Listbox,
	subcomponents: { ListboxItem },
	parameters: {
		layout: "padded",
	},
	args: {
		"aria-label": "Repositories",
		activation: "manual",
		loop: true,
		disabled: false,
		readOnly: false,
		value: [],
		onValueChange: fn(),
	},
	argTypes: { activation: { control: "inline-radio", options: ["manual", "automatic"] } },
	render: (args) => <Repositories {...args} />,
});
/** Press Space to toggle an option. With automatic activation, arrow keys also change the selection. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = canvas.getByRole("listbox", { name: "Repositories" });
		await expect(list).toHaveAttribute("aria-multiselectable", "true");
		await checkPattern(list, "listbox");
	},
});
/** Space toggles a choice without clearing the previous one. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{Home} {ArrowDown} ");
		const web = canvas.getByRole("option", { name: "Web app" });
		const server = canvas.getByRole("option", { name: "Server" });
		await expect(web).toHaveAttribute("aria-selected", "true");
		await expect(server).toHaveAttribute("aria-selected", "true");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			["Web app", "Server"],
			expect.anything(),
		);
		await userEvent.keyboard(" ");
		await expect(server).toHaveAttribute("aria-selected", "false");
		await expect(web).toHaveAttribute("aria-selected", "true");
	},
});
/** A disabled list advertises that choices cannot change. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listbox", { name: "Repositories" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
/** The empty message is outside the list of options. */
export const Empty = meta.story({
	render: (args) => <Repositories {...args} names={[]} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("option")).toBeNull();
		await expect(canvas.getByText("No repositories match your search.")).toBeVisible();
	},
});
/** A clipped name remains available to screen readers. */
export const LongName = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Repositories {...args} names={["Workspace administration and repository access settings"]} />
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
	globals: { theme: "dark" },
});

/** A caller can use the SDK change details to refuse a selection. */
export const Canceled = meta.story({
	args: {
		onValueChange: fn<NonNullable<ComponentProps<typeof Listbox>["onValueChange"]>>(
			(_next, details) => details.cancel(),
		),
	},
	render: (args) => <Repositories {...args} names={["Server"]} />,
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(args.onValueChange).toHaveBeenCalledWith(
			["Server"],
			expect.objectContaining({ reason: "item-press", canceled: true }),
		);
		await expect(canvas.getByRole("option", { name: "Server", selected: false })).toBeVisible();
	},
});
