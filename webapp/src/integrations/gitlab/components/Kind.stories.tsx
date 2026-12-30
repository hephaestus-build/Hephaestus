import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Distinguish an epic from the issues and tasks it contains.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-11" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-11" register="compact" />,
});
export const MergeRequest = meta.story({ render: () => <GuideSample id="GL-10" /> });
export const Issue = meta.story({ render: () => <GuideSample id="GL-12" /> });
export const Task = meta.story({ render: () => <GuideSample id="GL-13" /> });
export const Incident = meta.story({ render: () => <GuideSample id="GL-14" /> });
export const Ticket = meta.story({ render: () => <GuideSample id="GL-15" /> });
export const Objective = meta.story({ render: () => <GuideSample id="GL-16" /> });
export const KeyResult = meta.story({ render: () => <GuideSample id="GL-17" /> });
export const TestCase = meta.story({ render: () => <GuideSample id="GL-18" /> });
export const Requirement = meta.story({ render: () => <GuideSample id="GL-19" /> });
