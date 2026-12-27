import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Accordion, AccordionContent, AccordionItem, AccordionTrigger } from "./accordion";

const meta = preview.meta({
	component: Accordion,
	tags: ["autodocs"],
	subcomponents: { AccordionContent, AccordionItem, AccordionTrigger },
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
	args: { "aria-label": "Practice review details", onValueChange: fn() },
	render: (args) => (
		<Accordion {...args}>
			<AccordionItem value="decides">
				<AccordionTrigger>How it decides</AccordionTrigger>
				<AccordionContent>
					Hephaestus checks whether the pull request explains why the change was needed.
				</AccordionContent>
			</AccordionItem>
			<AccordionItem value="script">
				<AccordionTrigger>What can I change?</AccordionTrigger>
				<AccordionContent>
					Edit the practice to describe what counts as an explanation for your team.
				</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
});

export const Default = meta.story();

export const Keyboard = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas }) => {
		const decides = canvas.getByRole("button", { name: "How it decides" });
		const script = canvas.getByRole("button", { name: "What can I change?" });
		// Safari's default Tab order reaches a button only with an explicit tabindex.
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
		// One panel at a time.
		await expect(script).toHaveAttribute("aria-expanded", "true");
		await expect(decides).toHaveAttribute("aria-expanded", "false");
		await userEvent.keyboard(" ");
		await expect(script).toHaveAttribute("aria-expanded", "false");
	},
});

/** Under a record sheet's `h3` section, the trigger is an `h4`. */
export const HeadingLevel = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => (
		<Accordion>
			<AccordionItem value="decides">
				<AccordionTrigger headingLevel={4}>How it decides</AccordionTrigger>
				<AccordionContent>
					Hephaestus checks whether the pull request explains why the change was needed.
				</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 4, name: "How it decides" });
		await expect(heading).toContainElement(canvas.getByRole("button", { name: "How it decides" }));
	},
});

/** Give each section a boundary when it stands on its own. The whole heading opens the section. */
export const Card = meta.story({
	args: { defaultValue: ["decides"] },
	render: (args) => (
		<Accordion {...args}>
			<AccordionItem value="decides" variant="card">
				<AccordionTrigger>Who can see my feedback?</AccordionTrigger>
				<AccordionContent>
					<p className="text-muted-foreground">
						Your practice page is private. People who can read the pull request can see comments
						posted there.
					</p>
				</AccordionContent>
			</AccordionItem>
			<AccordionItem value="script" variant="card">
				<AccordionTrigger>Where can I ask a follow-up question?</AccordionTrigger>
				<AccordionContent>
					<p className="text-muted-foreground">
						Open a private conversation with Hephaestus from your practice page.
					</p>
				</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
	play: async ({ canvas }) => {
		const first = canvas.getByRole("button", { name: "Who can see my feedback?" });
		const second = canvas.getByRole("button", { name: /follow-up question/u });
		const text = canvas.getByText(/^Your practice page/u);
		const inset = text.getBoundingClientRect().left - first.getBoundingClientRect().left;
		await expect(inset).toBeGreaterThanOrEqual(12);
		await expect(Number.parseFloat(getComputedStyle(first).paddingInlineStart)).toBeCloseTo(
			inset,
			0,
		);
		await expect(second).toHaveAttribute("aria-expanded", "false");
		await expect(first).toHaveAttribute("aria-expanded", "true");
	},
});

/** A disabled trigger stays in the tab order, so a keyboard reader still finds it, and stays shut. */
export const Disabled = meta.story({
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
});

/** UI SDK issue #1057: a panel closed while it opens must not stay on the page. */
export const ClosedWhileOpening = meta.story({
	tags: ["!dev", "!autodocs"],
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
});

export const Multiple = meta.story({
	args: { multiple: true, defaultValue: ["decides"] },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		const script = canvas.getByRole("button", { name: "What can I change?" });
		script.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onValueChange).toHaveBeenCalledWith(
			["decides", "script"],
			expect.objectContaining({ reason: "trigger-press" }),
		);
		await expect(canvas.getByRole("button", { name: "How it decides" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await expect(script).toHaveAttribute("aria-expanded", "true");
	},
});

export const DarkMode = meta.story({
	tags: ["!dev", "!autodocs"],
	args: { defaultValue: ["decides"] },
	globals: { theme: "dark" },
});
