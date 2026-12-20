import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ToggleGroup } from "@/components/ui/toggle-group";
import { expectFocusRing, paintedLayers } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

import { ResponseButton, type ResponseTone } from "./ResponseButton";

const meta = preview.meta({
	component: ResponseButton,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { tone: "positive", value: "helpful", children: "Helpful" },
	decorators: [
		(Story) => (
			<ToggleGroup aria-label="Your response" spacing={2}>
				<Story />
			</ToggleGroup>
		),
	],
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

/** Each tone at rest in the first group, and pressed in the second. */
function RestAndPressed({ quiet = false }: { quiet?: boolean }) {
	return (
		<div className="flex flex-col gap-2 p-4">
			{[false, true].map((pressed) => (
				<ToggleGroup
					key={String(pressed)}
					aria-label={pressed ? "Pressed" : "At rest"}
					className="flex-wrap"
					spacing={2}
					multiple
					defaultValue={pressed ? [...TONES] : []}
				>
					{TONES.map((tone) => (
						<ResponseButton key={tone} value={tone} tone={tone} quiet={quiet}>
							{TONE_LABELS[tone]}
						</ResponseButton>
					))}
				</ToggleGroup>
			))}
		</div>
	);
}

/**
 * The responses themselves, at rest and pressed. Each tone owns a tint and wears no other, so the
 * agreeing and disputing choices read as opposites.
 */
export const Responses = meta.story({
	decorators: [],
	render: () => <RestAndPressed />,
	play: async ({ canvas, userEvent }) => {
		const atRest = within(canvas.getByRole("group", { name: "At rest" }));
		const chosen = within(canvas.getByRole("group", { name: "Pressed" }));
		for (const tone of TONES) {
			const rest = atRest.getByRole("button", { name: TONE_LABELS[tone], pressed: false });
			const pressed = chosen.getByRole("button", { name: TONE_LABELS[tone], pressed: true });
			await expect(groundOf(rest)).toBe(themeColor(rest, "button-outline"));
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
		}
		// Each group is one Tab stop, and the arrow keys move inside it.
		await userEvent.tab();
		await expect(atRest.getByRole("button", { name: TONE_LABELS.positive })).toHaveFocus();
		await userEvent.tab();
		for (const tone of TONES) {
			const pressed = chosen.getByRole("button", { name: TONE_LABELS[tone] });
			await expect(pressed).toHaveFocus();
			const ring = themeColor(pressed, "ring");
			await waitFor(async () => {
				await expectFocusRing(pressed);
				const { borderTopColor, boxShadow } = getComputedStyle(pressed);
				await expect(borderTopColor).toBe(ring);
				await expect(paintedLayers(boxShadow).join(" ")).toContain(ring);
			});
			await userEvent.keyboard("{ArrowRight}");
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
	decorators: [],
	render: () => <RestAndPressed quiet />,
	play: async ({ canvas }) => {
		for (const tone of TONES) {
			const rest = canvas.getByRole("button", { name: TONE_LABELS[tone], pressed: false });
			const pressed = canvas.getByRole("button", { name: TONE_LABELS[tone], pressed: true });
			await expect(groundOf(rest)).toBe("rgba(0, 0, 0, 0)");
			await expect(groundOf(pressed)).toBe(themeColor(pressed, TONE_BACKGROUNDS[tone]));
		}
	},
});

export const QuietDark = meta.story({ ...Quiet.input, globals: { theme: "dark" } });
