import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import w from "./Work.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the file tree, patches and line comments together. */
export const Default = meta.story({
	render: () => <Sample ids={[306]} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("a53d2b1")).toBeVisible();
		await expect(canvas.getByText("+5")).toBeVisible();
		await expect(canvas.getAllByText("−1")).toHaveLength(2);
		await expect(canvas.getByText(/wants to merge 2 commits into/u)).toBeVisible();
	},
});
export const Split = meta.story({ render: () => <Sample ids={[307]} /> });
export const NarrowSplit = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<div className={s.base}>
			<div className={w.phone}>
				<Sample ids={[307]} register="compact" />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByText(/return departuresFor/u);
		await expect(first).toBeVisible();
		await expect(second).not.toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[306]} register="compact" />,
});
