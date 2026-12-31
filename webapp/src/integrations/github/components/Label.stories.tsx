import { cn } from "cn";
import preview from "#.storybook/preview";
import { Label as Badge } from "@/integrations/github/components/Label";
import s from "@/integrations/github/foundations/Primer.module.css";

const labelExample = () => (
	<div className={cn(s.base, s.group)}>
		{(
			[
				"default",
				"primary",
				"secondary",
				"accent",
				"success",
				"attention",
				"danger",
				"done",
			] as const
		).map((tone, i) => (
			<Badge
				key={tone}
				tone={tone}
				size={i % 2 === 0 ? "small" : "large"}
				text={
					["Public", "Owner", "Member", "Contributor", "Verified", "Pending", "Failed", "Done"][
						i
					] ?? tone
				}
			/>
		))}
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Add a short role, category or visibility marker. */
export const Default = meta.story({ render: () => labelExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => labelExample(),
});
