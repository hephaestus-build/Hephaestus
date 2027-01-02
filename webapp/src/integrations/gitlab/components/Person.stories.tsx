import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Show a name and username with an optional role.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-130" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-130" register="compact" />,
});
export const Maintainer = meta.story({ render: () => <GuideSample id="GL-131" /> });
export const Developer = meta.story({ render: () => <GuideSample id="GL-132" /> });
export const Bot = meta.story({ render: () => <GuideSample id="GL-134" /> });
export const Group = meta.story({ render: () => <GuideSample id="GL-21" /> });
