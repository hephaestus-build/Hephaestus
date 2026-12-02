import { useId } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Checkbox } from "@/components/ui/checkbox";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

const meta = preview.meta({
	parameters: { layout: "padded", controls: { disable: true } },
});

export const CheckboxControl = meta.story({
	render: () => <Checkbox aria-label="Include archived repositories" />,
	play: async ({ canvas, userEvent }) => {
		const checkbox = canvas.getByRole("checkbox", {
			name: "Include archived repositories",
			checked: false,
		});
		await expect(checkbox).toHaveAttribute("data-unchecked");
		await expect(getComputedStyle(checkbox).borderTopColor).toBe(
			themeColor(checkbox, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(checkbox).toHaveAttribute("data-checked");
		await expect(checkbox).toBeChecked();
		await expect(getComputedStyle(checkbox).backgroundColor).toBe(themeColor(checkbox, "primary"));
		await expectFocusRing(checkbox);
		await userEvent.keyboard(" ");
		await expect(checkbox).toHaveAttribute("data-unchecked");
		await userEvent.tab();
	},
});

export const CheckboxDark = meta.story({ ...CheckboxControl.input, globals: { theme: "dark" } });

function DigestFrequency() {
	const weeklyId = useId();
	const monthlyId = useId();
	return (
		<RadioGroup aria-label="Digest frequency">
			<label htmlFor={weeklyId} className="flex items-center gap-2">
				<RadioGroupItem id={weeklyId} value="weekly" />
				Weekly
			</label>
			<label htmlFor={monthlyId} className="flex items-center gap-2">
				<RadioGroupItem id={monthlyId} value="monthly" />
				Monthly
			</label>
		</RadioGroup>
	);
}

export const RadioControl = meta.story({
	render: () => <DigestFrequency />,
	play: async ({ canvas, userEvent }) => {
		const radio = canvas.getByRole("radio", { name: "Weekly", checked: false });
		await expect(radio).toHaveAttribute("data-unchecked");
		await expect(getComputedStyle(radio).borderTopColor).toBe(
			themeColor(radio, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(radio).toHaveAttribute("data-checked");
		await expect(radio).toBeChecked();
		await expectFocusRing(radio);
	},
});

export const RadioDark = meta.story({ ...RadioControl.input, globals: { theme: "dark" } });
