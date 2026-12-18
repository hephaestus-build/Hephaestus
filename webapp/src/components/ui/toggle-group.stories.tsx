import { CodeIcon, TextIcon } from "lucide-react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";

/**
 * A regression suite for one ARIA invariant, not a design-system entry for the primitive.
 *
 * ARIA 1.2 lists `aria-orientation` as used in `scrollbar`, `select`, `separator`, `slider`,
 * `tablist` and `toolbar`. `group` is not one of them, so a `role="group"` carrying it fails axe's
 * `aria-allowed-attr`. Both Base UI and Radix have shipped that combination before
 * (radix-ui/primitives#964), and the composite behaviour these groups rely on is the same code that
 * once emitted it — so the absence is asserted here rather than assumed to stay true.
 *
 * The visual axis stays readable from `data-orientation`, which is what the styles key off.
 *
 * @see https://www.w3.org/TR/wai-aria-1.2/#group
 */
const meta = preview.meta({
	component: ToggleGroup,
	parameters: { layout: "padded", chromatic: { disableSnapshot: true } },
	tags: ["autodocs"],
});

function ViewSwitch({ orientation }: { orientation?: "horizontal" | "vertical" }) {
	return (
		<ToggleGroup
			orientation={orientation}
			variant="outline"
			size="sm"
			defaultValue={["rendered"]}
			aria-label="How to show the feedback"
		>
			<ToggleGroupItem value="rendered">
				<TextIcon aria-hidden />
				Rendered
			</ToggleGroupItem>
			<ToggleGroupItem value="source">
				<CodeIcon aria-hidden />
				Source
			</ToggleGroupItem>
		</ToggleGroup>
	);
}

/**
 * The default axis. The group keeps `role="group"` and carries no `aria-orientation`, while the
 * visual axis stays readable from `data-orientation` for styling.
 */
export const HorizontalHasNoAriaOrientation = meta.story({
	// The point of these two is a whole configured group, so `args` never reaches the primitive and
	// the panel would edit nothing. Disabled rather than left to look live.
	parameters: { controls: { disable: true } },
	render: () => <ViewSwitch />,
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", {
			name: "How to show the feedback",
		});
		await expect(group).not.toHaveAttribute("aria-orientation");
		await expect(group).toHaveAttribute("data-orientation", "horizontal");
	},
});

/**
 * The axis a caller actually changes. `orientation` reaches the primitive — so `CompositeRoot`
 * moves focus with Up/Down rather than Left/Right — without the attribute coming back.
 */
export const VerticalHasNoAriaOrientation = meta.story({
	parameters: { controls: { disable: true } },
	render: () => <ViewSwitch orientation="vertical" />,
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", {
			name: "How to show the feedback",
		});
		await expect(group).not.toHaveAttribute("aria-orientation");
		await expect(group).toHaveAttribute("data-orientation", "vertical");
	},
});

/**
 * The change of one toggle saves. The group keeps its value, its look and its focus, and ignores
 * presses. The toggle that saves keeps its label and shows its spinner after a second.
 */
export const Pending = meta.story({
	args: { onValueChange: fn() },
	render: ({ onValueChange }) => (
		<ToggleGroup
			variant="button"
			spacing={2}
			value={["rendered"]}
			onValueChange={onValueChange}
			pending
			aria-label="How to show the feedback"
		>
			<ToggleGroupItem value="rendered" pending>
				<TextIcon aria-hidden />
				Rendered
			</ToggleGroupItem>
			<ToggleGroupItem value="source">
				<CodeIcon aria-hidden />
				Source
			</ToggleGroupItem>
		</ToggleGroup>
	),
	play: async ({ args, canvas, userEvent }) => {
		const saving = canvas.getByRole("button", { name: "Rendered", pressed: true });
		const waiting = canvas.getByRole("button", { name: "Source", pressed: false });
		for (const toggle of [saving, waiting]) {
			await expect(toggle).toHaveAttribute("aria-disabled", "true");
			await expect(getComputedStyle(toggle).opacity).toBe("1");
		}
		await userEvent.tab();
		await expect(saving).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(waiting);
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await waitFor(async () => expect(saving.querySelector('[data-slot="spinner"]')).toBeVisible(), {
			timeout: 3000,
		});
		await expect(saving.querySelector(`[data-slot="spinner"] + svg`)).not.toBeVisible();
		await expect(saving).toHaveAccessibleName("Rendered");
		await expect(waiting.querySelector('[data-slot="spinner"]')).toBeNull();
	},
});
