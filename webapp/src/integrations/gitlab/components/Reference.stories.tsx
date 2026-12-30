import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { referenceExample } from "@/integrations/gitlab/foundations/Lifecycle/reference-example";
import { ItemReference } from "@/integrations/items/ItemReference";

/** Use a short GitLab reference in a sentence when the project is clear. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("short"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

export const MergeRequest = meta.story({ render: () => <GuideSample id="GL-140" /> });
export const MergeRequestPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-140" />,
});
export const Issue = meta.story({ render: () => <GuideSample id="GL-141" /> });
export const Epic = meta.story({ render: () => <GuideSample id="GL-142" /> });
export const Project = meta.story({ render: () => <GuideSample id="GL-143" /> });
export const Commit = meta.story({ render: () => <GuideSample id="GL-146" /> });
export const Group = meta.story({ render: () => <GuideSample id="GL-145" /> });
export const Mention = meta.story({ render: () => <GuideSample id="GL-148" /> });
export const Label = meta.story({ render: () => <GuideSample id="GL-149" /> });
export const Milestone = meta.story({ render: () => <GuideSample id="GL-150" /> });
export const Iteration = meta.story({ render: () => <GuideSample id="GL-151" /> });
export const Snippet = meta.story({ render: () => <GuideSample id="GL-152" /> });
export const Ambiguous = meta.story({ render: () => <GuideSample id="GL-153" /> });
export const Unavailable = meta.story({ render: () => <GuideSample id="GL-154" /> });
export const Removed = meta.story({ render: () => <GuideSample id="GL-155" /> });
