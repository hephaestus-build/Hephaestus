import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Fork } from "./Fork";
import s from "@/integrations/figma/foundations/tokens.module.css";

const meta = preview.meta({
	component: Fork,
	parameters: { layout: "padded" },
	decorators: [caption("Fork")],
	args: { labels: ["Yes", "No"] },
	render: (args) => (
		<div className={s.fork}>
			<Fork {...args} />
		</div>
	),
});
export const Default = meta.story({});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
