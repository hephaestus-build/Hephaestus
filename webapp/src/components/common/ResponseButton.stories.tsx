import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { expectFocusRing, paintedLayers } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

import { ResponseButton, type ResponseTone } from "./ResponseButton";

const meta = preview.meta({
	component: ResponseButton,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { tone: "positive", pressed: false, children: "Helpful" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Helpful" });
		await expect(button).toHaveAttribute("aria-pressed", "false");
		await expect(button).not.toHaveAttribute("data-pressed");
		await expect(groundOf(button)).toBe(themeColor(button, "button-outline"));
	},
});

/** What each tone is called where a reader meets it, so a row reads as the real choices. */
const TONE_LABELS: Record<ResponseTone, string> = {
	positive: "Helpful",
	negative: "Not helpful",
	neutral: "Not sure",
};

const TONES = ["positive", "negative", "neutral"] as const;
const TONE_BACKGROUNDS = {
	positive: "success-pressed",
	negative: "destructive-pressed",
	neutral: "muted",
} as const;

const groundOf = (button: HTMLElement) => getComputedStyle(button).backgroundColor;

/** The two buttons a tone renders in this story: the one at rest and the pressed one. */
function restAndPressed(buttons: HTMLElement[]): [HTMLElement, HTMLElement] {
	const [rest, pressed] = buttons;
	if (!rest || !pressed) {
		throw new Error("Each tone renders one response at rest and one pressed.");
	}
	return [rest, pressed];
}

/**
 * The responses themselves, at rest and pressed. Each tone owns a tint and wears no other, so the
 * agreeing and disputing choices read as opposites.
 */
export const Responses = meta.story({
	render: () => (
		<div className="flex flex-col gap-2 p-4">
			{[false, true].map((pressed) => (
				<div key={String(pressed)} className="flex flex-wrap gap-2">
					{TONES.map((tone) => (
						<ResponseButton key={tone} tone={tone} pressed={pressed}>
							{TONE_LABELS[tone]}
						</ResponseButton>
					))}
				</div>
			))}
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		for (const tone of TONES) {
			const [rest, pressed] = restAndPressed(
				canvas.getAllByRole("button", { name: TONE_LABELS[tone] }),
			);
			await expect(rest).toHaveAttribute("aria-pressed", "false");
			await expect(pressed).toHaveAttribute("aria-pressed", "true");
			await expect(rest).not.toHaveAttribute("data-pressed");
			await expect(pressed).toHaveAttribute("data-pressed");
			await expect(groundOf(rest)).toBe(themeColor(rest, "button-outline"));
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
			await userEvent.tab();
			await expect(rest).toHaveFocus();
		}
		for (const tone of TONES) {
			const pressed = canvas.getByRole("button", { name: TONE_LABELS[tone], pressed: true });
			await userEvent.tab();
			const ring = themeColor(pressed, "ring");
			await waitFor(async () => {
				await expectFocusRing(pressed);
				const { borderTopColor, boxShadow } = getComputedStyle(pressed);
				await expect(borderTopColor).toBe(ring);
				await expect(paintedLayers(boxShadow).join(" ")).toContain(ring);
			});
		}
	},
});

export const ResponsesDark = meta.story({
	...Responses.input,
	globals: { theme: "dark" },
});

/**
 * Quiet responses, as the practice feedback card draws its ratings: no border and no ground at
 * rest, so they sit below the card's action, and the same tint as an outlined response once pressed.
 */
export const Quiet = meta.story({
	render: () => (
		<div className="flex flex-col gap-2 p-4">
			{[false, true].map((pressed) => (
				<div key={String(pressed)} className="flex flex-wrap gap-2">
					{TONES.map((tone) => (
						<ResponseButton key={tone} tone={tone} pressed={pressed} quiet>
							{TONE_LABELS[tone]}
						</ResponseButton>
					))}
				</div>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const tone of TONES) {
			const [rest, pressed] = restAndPressed(
				canvas.getAllByRole("button", { name: TONE_LABELS[tone] }),
			);
			await expect(rest).not.toHaveAttribute("data-pressed");
			await expect(pressed).toHaveAttribute("data-pressed");
			await expect(groundOf(rest)).toBe("rgba(0, 0, 0, 0)");
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
		}
	},
});

export const QuietDark = meta.story({ ...Quiet.input, globals: { theme: "dark" } });
