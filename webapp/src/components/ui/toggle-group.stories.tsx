import { CodeIcon, TextIcon } from "lucide-react";
import { expect } from "storybook/test";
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
