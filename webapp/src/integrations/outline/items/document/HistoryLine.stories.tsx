import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { HistoryLine } from "./RevisionHistory";

const meta = preview.meta({
	component: HistoryLine,
	args: examples.HistoryLine,
	decorators: [
		(Story) => (
			<PartStage name="HistoryLine">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Current = meta.story({ args: { entry: d.current } });
export const Deleted = meta.story({ args: { entry: d.deletedVersion } });
export const Many = meta.story({
	args: { entry: { ...d.previous, editors: [d.mira, d.rue, d.sol] } },
});
export const ViaApi = meta.story({ args: { entry: { ...d.previous, via: "API" } } });
export const ViaMcp = meta.story({ args: { entry: { ...d.previous, via: "MCP" } } });
export const Restored = meta.story({ args: { entry: d.restored } });
export const FromTrash = meta.story({ args: { entry: d.retrieved } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
