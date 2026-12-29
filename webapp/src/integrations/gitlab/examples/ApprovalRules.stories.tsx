import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabRules } from "@/integrations/gitlab/items/pull-request/Review";

// Check the eligible people and the required count for each rule.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-171" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-171" register="compact" />,
});
export const Satisfied = meta.story({ render: () => <GuideSample id="GL-172" /> });
export const CodeOwners = meta.story({ render: () => <GuideSample id="GL-137" /> });
export const Optional = meta.story({
	render: () => (
		<GitLabRules
			register="native"
			rules={[{ name: "Documentation", required: 0, approvedBy: [] }]}
		/>
	),
});
