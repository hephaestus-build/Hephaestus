import { type ComponentProps, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { grammar, merge } from "@/stories/integrations/examples";
import { SourceChoice } from "./SourceChoice";

function Choose({ source, checked, onCheckedChange }: ComponentProps<typeof SourceChoice>) {
	const [selected, setSelected] = useState(checked);
	return (
		<SourceChoice
			source={source}
			checked={selected}
			onCheckedChange={(next, event) => {
				setSelected(next);
				onCheckedChange(next, event);
			}}
		/>
	);
}
const meta = preview.meta({
	component: SourceChoice,
	parameters: { layout: "padded" },
	args: {
		source: grammar.source({ provider: merge.origin.provider, serverUrl: merge.url }),
		checked: false,
		onCheckedChange: fn(),
	},
});
export const ChooseAndClear = meta.story({
	render: Choose,
	play: async ({ canvas, userEvent }) => {
		const box = canvas.getByRole("checkbox", { name: /GitLab.*code.example.org/u });
		await userEvent.click(canvas.getByText("GitLab"));
		await expect(box).toBeChecked();
		await userEvent.keyboard(" ");
		await expect(box).not.toBeChecked();
	},
});
