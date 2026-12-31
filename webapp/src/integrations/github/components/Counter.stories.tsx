import { cn } from "cn";
import preview from "#.storybook/preview";
import { Counter } from "@/integrations/github/components/Counter";
import s from "@/integrations/github/foundations/Primer.module.css";

const counterExample = () => (
	<div className={cn(s.base, s.group)}>
		<Counter count={0} />
		<Counter count={12} />
		<Counter count={1608} variant="primary" />
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show a count next to its subject. */
export const Default = meta.story({ render: () => counterExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => counterExample(),
});
