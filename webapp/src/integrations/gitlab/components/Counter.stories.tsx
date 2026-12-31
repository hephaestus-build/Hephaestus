import { cn } from "cn";
import preview from "#.storybook/preview";
import { Counter } from "@/integrations/gitlab/components/Counter";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const counterExample = () => (
	<div className={cn(css.base, css.row)}>
		{[0, 1, 18, 1024].map((count) => (
			<Counter count={count} key={count} />
		))}
	</div>
);

// Show the exact number of items in a list or tab.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => counterExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => counterExample(),
});
