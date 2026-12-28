import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSolidFocusLine } from "@/stories/focus";
import { settledPopup } from "@/stories/overlay";

import { type InfoLine, InfoLines, InfoTip } from "./InfoTip";

const LINES: readonly InfoLine[] = [
	{ term: "Counted:", text: "over the last 30 days." },
	{ term: "Not a grade:", text: "each figure comes from AI review of your work and can be wrong." },
];

const meta = preview.meta({
	component: InfoTip,
	parameters: { layout: "padded" },
	args: { label: "About your figures", children: <InfoLines lines={LINES} /> },
	render: (args) => (
		<div className="flex items-center gap-1 text-sm text-muted-foreground">
			Your figures
			<InfoTip {...args} />
		</div>
	),
});

/**
 * The (i) button has no border, so its focus line is the outline: a solid line in the ring colour
 * under the same half-transparent ring a `Button` wears.
 */
export const KeyboardFocus = meta.story({
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "About your figures" });
		await expect(getComputedStyle(button).outlineStyle).toBe("none");
		await userEvent.tab();
		await expectSolidFocusLine(button);
	},
});

/** Tab passes the button without a panel. Enter opens it and moves focus in; Escape returns it. */
export const OpensOnEnter = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		const button = canvas.getByRole("button", { name: "About your figures" });
		await expect(button).toHaveFocus();
		await expect(button).toHaveAttribute("aria-expanded", "false");
		await userEvent.keyboard("{Enter}");
		const panel = await screen.findByRole("dialog", { name: "About your figures" });
		await waitFor(async () => {
			await expect(panel).toHaveFocus();
		});
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => {
			await expect(button).toHaveFocus();
		});
	},
});

/** A press or a tap opens the panel, so a touch screen reads it too; Escape closes it. */
export const OpensOnPress = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About your figures" }));
		const panel = await screen.findByRole("dialog", { name: "About your figures" });
		await expect(panel).toHaveTextContent("can be wrong.");
		// The panel names itself first, and each line leads with its term in bold.
		await expect(panel.querySelector("p")).toHaveTextContent(/^About your figures$/u);
		await expect(within(panel).getByText("Not a grade:").tagName).toBe("STRONG");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => {
			await expect(screen.queryByRole("dialog")).toBeNull();
		});
	},
});

/** A pointer resting on the button opens the panel. */
export const OpensOnHover = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByRole("button", { name: "About your figures" }));
		const panel = await screen.findByRole("dialog", { name: "About your figures" });
		await waitFor(async () => {
			await expect(panel).toBeVisible();
		});
	},
});

/** The panel can lead with an explanation while its button keeps a short accessible name. */
export const WithLead = meta.story({
	args: { lead: "These figures describe your reviewed work." },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: args.label }));
		const popup = await settledPopup();
		await expect(within(document.body).getByRole("dialog", { name: args.label })).toBe(popup);
		const panel = within(popup);
		await expect(panel.getByText("These figures describe your reviewed work.")).toBeVisible();
		await expect(popup).toHaveTextContent("Counted: over the last 30 days.");
		await expect(panel.queryByText(args.label, { exact: true, ignore: ".sr-only" })).toBeNull();
	},
});

/** Without a lead, the short label heads the panel, above the explanation. */
export const DefaultLead = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: args.label }));
		const popup = await settledPopup();
		await expect(within(document.body).getByRole("dialog", { name: args.label })).toBe(popup);
		const panel = within(popup);
		await expect(panel.getByText(args.label, { exact: true })).toBeVisible();
		await expect(popup).toHaveTextContent("Counted: over the last 30 days.");
	},
});

/** Left open, as the panel reads in a screenshot. */
export const Open = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About your figures" }));
		const panel = await screen.findByRole("dialog", { name: "About your figures" });
		await waitFor(async () => {
			await expect(panel).toBeVisible();
		});
	},
});

export const Dark = meta.story({ ...Open.input, globals: { theme: "dark" } });

/** At 390 px the panel keeps inside the screen. */
export const Phone = meta.story({
	...Open.input,
	globals: { viewport: { value: "phone390" } },
	play: async (context) => {
		await Open.play(context);
		const panel = await screen.findByRole("dialog", { name: "About your figures" });
		await expect(panel.getBoundingClientRect().right).toBeLessThanOrEqual(390);
	},
});
