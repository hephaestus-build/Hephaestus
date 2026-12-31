import { cn } from "cn";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const markExample = (r: Register) => (
	<div className={cn(css.base, css.row)}>
		{[12, 16, 24, r === "compact" ? 32 : 48].map((size) => (
			<Mark key={size} size={size} aria-hidden={false} />
		))}
	</div>
);

// Identify GitLab at a small size.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => markExample("native") });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => markExample("native"),
});
