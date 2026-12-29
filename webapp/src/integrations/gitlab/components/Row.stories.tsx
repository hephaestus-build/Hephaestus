import preview from "#.storybook/preview";
import { underReview } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabRow } from "@/integrations/gitlab/items/pull-request/Work";

import { referenceExample } from "@/integrations/gitlab/foundations/Lifecycle/reference-example";
import { ItemReference } from "@/integrations/items/ItemReference";

/** Use a work row to compare the title, project, people and pipeline results in a list. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("rich"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

export const Issue = meta.story({ render: () => <GuideSample id="GL-211" /> });
export const IssuePhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-211" register="compact" />,
});
export const LongTitle = meta.story({ render: () => <GuideSample id="GL-216" /> });
export const RightToLeft = meta.story({ render: () => <GuideSample id="GL-217" /> });

export const MergeRequest = meta.story({
	render: () => <GitLabRow register="native" item={underReview} />,
});
