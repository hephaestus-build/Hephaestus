import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Progress } from "@/integrations/github/components/Progress";
import s from "@/integrations/github/foundations/Primer.module.css";

const progressExample = () => (
	<div className={cn(s.base, s.stack)}>
		{(["small", "medium", "large"] as const).map((size, i) => (
			<div key={size} className={s.stack}>
				<small className={s.muted}>{i * 2} of 4 files viewed</small>
				<Progress size={size} total={4} value={i * 2} label={`Viewed files · ${size}`} />
			</div>
		))}
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show measured progress toward a total. */
export const Default = meta.story({
	render: () => progressExample(),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("progressbar", { name: "Viewed files · small" })).toHaveAttribute(
			"aria-valuetext",
			"0 of 4",
		);
		await expect(
			canvas.getByRole("progressbar", { name: "Viewed files · medium" }),
		).toHaveAttribute("aria-valuetext", "2 of 4");
		await expect(canvas.getByRole("progressbar", { name: "Viewed files · large" })).toHaveAttribute(
			"aria-valuetext",
			"4 of 4",
		);
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => progressExample(),
});
