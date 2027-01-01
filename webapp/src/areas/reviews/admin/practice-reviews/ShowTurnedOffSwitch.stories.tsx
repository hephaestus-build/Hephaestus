import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";

import { ShowTurnedOffSwitch } from "./ShowTurnedOffSwitch";

const meta = preview.meta({
	component: ShowTurnedOffSwitch,
	args: { checked: false, onCheckedChange: fn(), hidden: 3 },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const show = canvas.getByRole("switch", { name: "Show turned-off practices (3 hidden)" });
		await expect(show).not.toBeChecked();
		await userEvent.click(show);
		await expect(args.onCheckedChange).toHaveBeenCalledWith(true, expect.anything());
	},
});

/** The switch shows the turned-off practices, so it hides none and names no count. */
export const On = meta.story({
	args: { checked: true, hidden: 0 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Show turned-off practices" })).toBeChecked();
	},
});

/**
 * The count keeps the place of two digits while nothing is hidden, as before the practices arrive.
 * The switch is then as wide as with a count below 100, and the row of filters around it does not
 * wrap when one appears.
 */
export const NothingHidden = meta.story({
	args: { hidden: 0 },
	render: (args) => (
		<div className="flex flex-col items-start gap-2">
			<ShowTurnedOffSwitch {...args} />
			<ShowTurnedOffSwitch {...args} hidden={1} />
			<ShowTurnedOffSwitch {...args} hidden={12} />
		</div>
	),
	play: async ({ canvas }) => {
		const none = canvas.getByRole("switch", { name: "Show turned-off practices" });
		const one = canvas.getByRole("switch", { name: "Show turned-off practices (1 hidden)" });
		const twelve = canvas.getByRole("switch", { name: "Show turned-off practices (12 hidden)" });
		await expect(none.parentElement?.offsetWidth).toBe(one.parentElement?.offsetWidth);
		await expect(none.parentElement?.offsetWidth).toBe(twelve.parentElement?.offsetWidth);
	},
});

/** A list that counts nothing, so the switch has no place for a count. */
export const WithoutCount = meta.story({
	args: { hidden: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Show turned-off practices" })).toBeVisible();
		await expect(canvas.queryByText(/hidden\)/u)).not.toBeInTheDocument();
	},
});
