import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, userEvent, waitFor } from "storybook/test";

import { Accordion, AccordionContent, AccordionItem, AccordionTrigger } from "./accordion";

/**
 * The same props as `ui/accordion`, with UI SDK behind them. Tab moves between the triggers, and
 * Enter or Space opens and closes a panel. One panel is open at a time unless `multiple` is set.
 */
const meta = {
	component: AccordionItem,
	parameters: { layout: "padded" },
	args: { value: "decides", variant: "default" },
	render: (args) => (
		<Accordion aria-label="Practice review details">
			<AccordionItem {...args}>
				<AccordionTrigger>How it decides</AccordionTrigger>
				<AccordionContent>Judge whether the change explains why it was made.</AccordionContent>
			</AccordionItem>
			<AccordionItem value="script" variant={args.variant}>
				<AccordionTrigger>Practice script</AccordionTrigger>
				<AccordionContent>definePracticeScript(…)</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
} satisfies Meta<typeof AccordionItem>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Keyboard: Story = {
	play: async ({ canvas }) => {
		const decides = canvas.getByRole("button", { name: "How it decides" });
		const script = canvas.getByRole("button", { name: "Practice script" });
		// Safari's default Tab order reaches a button only with an explicit tabindex, as Base UI sets it.
		await expect(decides).toHaveAttribute("tabindex", "0");
		await userEvent.tab();
		await expect(decides).toHaveFocus();
		await expect(decides).toHaveAttribute("aria-expanded", "false");
		await userEvent.keyboard("{Enter}");
		await expect(decides).toHaveAttribute("aria-expanded", "true");
		await expect(await canvas.findByRole("region", { name: "How it decides" })).toHaveTextContent(
			/explains why/u,
		);
		await userEvent.tab();
		await expect(script).toHaveFocus();
		await userEvent.keyboard(" ");
		// One panel at a time, as `ui/accordion` does.
		await expect(script).toHaveAttribute("aria-expanded", "true");
		await expect(decides).toHaveAttribute("aria-expanded", "false");
		await userEvent.keyboard(" ");
		await expect(script).toHaveAttribute("aria-expanded", "false");
	},
};

/** Under a record sheet's `h3` section, the trigger is an `h4`. */
export const HeadingLevel: Story = {
	render: () => (
		<Accordion>
			<AccordionItem value="decides">
				<AccordionTrigger headingLevel={4}>How it decides</AccordionTrigger>
				<AccordionContent>Judge whether the change explains why it was made.</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 4, name: "How it decides" });
		await expect(heading).toContainElement(canvas.getByRole("button", { name: "How it decides" }));
	},
};

export const Card: Story = {
	args: { variant: "card" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "How it decides" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Practice script" })).toBeVisible();
	},
};

/** A disabled trigger stays in the tab order, so a keyboard reader still finds it, and stays shut. */
export const Disabled: Story = {
	args: { disabled: true },
	play: async ({ canvas }) => {
		const decides = canvas.getByRole("button", { name: "How it decides" });
		await expect(decides).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await expect(decides).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(decides).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.queryByRole("region", { name: "How it decides" })).not.toBeInTheDocument();
	},
};

/** UI SDK issue #1057: a panel closed while it opens must not stay on the page. */
export const ClosedWhileOpening: Story = {
	play: async ({ canvas }) => {
		const decides = canvas.getByRole("button", { name: "How it decides" });
		decides.click();
		decides.click();
		await expect(decides).toHaveAttribute("aria-expanded", "false");
		await waitFor(async () => {
			await expect(
				canvas.queryByRole("region", { name: "How it decides" }),
			).not.toBeInTheDocument();
		});
		await expect(canvas.queryByText(/explains why/u)).not.toBeInTheDocument();
	},
};
