import { KeyRound, Monitor } from "lucide-react";
import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Section } from "./Section";
import { SettingsSections } from "./SettingsSections";

const meta = preview.meta({
	component: SettingsSections,
	parameters: { layout: "padded" },
	args: {
		sections: [
			{
				id: "passkeys",
				icon: <KeyRound aria-hidden />,
				label: "Passkeys",
				content: <Section title="Passkeys">Use your device to sign in without a password.</Section>,
			},
			{
				id: "sessions",
				icon: <Monitor aria-hidden />,
				label: "Active sessions",
				content: <Section title="Active sessions">Firefox on macOS · This device</Section>,
			},
		],
	},
});

/** Wide pages keep the section links next to the content. */
export const SideBySide = meta.story({
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "Active sessions" });
		await expect(link).toHaveAttribute("href", "#sessions");
		await userEvent.tab();
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expect(
			canvas.getByRole("region", { name: "Active sessions" }).parentElement,
		).toHaveAttribute("id", "sessions");
	},
});

/** A narrow panel offers the same destinations from a menu. */
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const trigger = canvas.getByRole("button", { name: "Jump to a section" });
		await userEvent.click(trigger);
		const item = await screen.findByRole("menuitem", { name: "Active sessions" });
		await expect(item).toHaveAttribute("href", "#sessions");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});
