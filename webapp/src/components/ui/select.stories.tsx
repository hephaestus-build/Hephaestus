import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { changeSourceInput } from "@/stories/change-source-input";
import { expectSettledVisible } from "@/stories/overlay";

/** The spinner is decoration, hidden from assistive technology, so no query by role finds it. */
const SPINNER = '[data-slot="spinner"]';

const ITEMS = [
	{ value: "propose", label: "Propose" },
	{ value: "deliver", label: "Deliver" },
] as const;

function ModeSelect({
	pending,
	onValueChange,
}: {
	pending?: boolean;
	onValueChange?: ComponentProps<typeof Select<"propose" | "deliver">>["onValueChange"];
}) {
	return (
		<Select items={ITEMS} defaultValue="propose" onValueChange={onValueChange}>
			<SelectTrigger aria-label="Feedback mode" pending={pending}>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Feedback mode">
				<SelectItem value="propose">Propose</SelectItem>
				<SelectItem value="deliver">Deliver</SelectItem>
			</SelectContent>
		</Select>
	);
}

/** `pending` on the trigger shows progress after a second and does not block a new choice. */
const meta = preview.meta({
	component: ModeSelect,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { onValueChange: fn() },
});

export const Default = meta.story();

export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Feedback mode" });
		await waitFor(async () => expect(trigger.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
		await userEvent.click(trigger);
		await expectSettledVisible(await screen.findByRole("option", { name: "Deliver" }));
	},
});

/** A choice made from the keyboard says so: the caller gets UI SDK's change details with the value. */
export const KeyboardChoiceSaysSo = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const { user, keyboardSource } = changeSourceInput(userEvent);
		canvas.getByRole("combobox", { name: "Feedback mode" }).focus();
		await user.keyboard("{Enter}");
		await expectSettledVisible(await screen.findByRole("option", { name: "Deliver" }));
		await user.keyboard("{ArrowDown}{Enter}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"deliver",
			expect.objectContaining({ source: keyboardSource }),
		);
	},
});
