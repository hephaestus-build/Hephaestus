import preview from "#.storybook/preview";
import { Selection } from "@/integrations/figma/examples/DesignCanvas";
import { SaveMap } from "@/integrations/figma/examples/trail";
import { caption } from "@/integrations/figma/foundations/caption";
import s from "@/integrations/figma/foundations/tokens.module.css";

const meta = preview.meta({
	component: Selection,
	parameters: { layout: "padded" },
	decorators: [caption("Selection")],
	args: { kind: "instance", width: 216, height: 40, children: <SaveMap /> },
	render: (args) => (
		<div className={s.measure}>
			<Selection {...args} />
		</div>
	),
});
export const Default = meta.story({});
export const Frame = meta.story({ args: { kind: "frame" } });
export const MainComponent = meta.story({ args: { kind: "component" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
