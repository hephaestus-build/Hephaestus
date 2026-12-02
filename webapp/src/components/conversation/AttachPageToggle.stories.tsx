import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, userEvent } from "storybook/test";

import { Stateful } from "@/stories/stateful";

import { AttachPageToggle } from "./AttachPageToggle";

const meta = {
	component: AttachPageToggle,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { attached: false, onAttachedChange: fn() },
	render: (args) => (
		<Stateful initial={args.attached}>
			{(attached, setAttached) => (
				<AttachPageToggle
					attached={attached}
					onAttachedChange={(next) => {
						setAttached(next);
						args.onAttachedChange(next);
					}}
				/>
			)}
		</Stateful>
	),
} satisfies Meta<typeof AttachPageToggle>;

export default meta;
type Story = StoryObj<typeof meta>;

/** Off by default: Hephaestus reads the page only for a question that the person attached it to. */
export const Off: Story = {
	play: async ({ args, canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Attach this page" });
		await expect(toggle).toHaveAttribute("aria-pressed", "false");
		await userEvent.click(toggle);
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(args.onAttachedChange).toHaveBeenCalledWith(true);
	},
};

/** Attached. The page tools never reach it: what goes to the person's model is the person's choice. */
export const Attached: Story = {
	args: { attached: true },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("button", { name: "Attach this page" });
		await expect(toggle).toHaveAttribute("aria-pressed", "true");
		await expect(toggle).toHaveAttribute("data-agent-hidden");
	},
};
