import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabEnvironment } from "./Project";

// Show which revision is available for review.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-34" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-34" register="compact" />,
});

export const Stopping = meta.story({
	render: () => (
		<GitLabEnvironment
			register="native"
			name="review/search"
			phase="stopping"
			age="22 minutes ago"
			sha="cc784f29"
		/>
	),
});
export const Stopped = meta.story({
	render: () => (
		<GitLabEnvironment
			register="native"
			name="review/search"
			phase="stopped"
			age="24 minutes ago"
			sha="cc784f29"
		/>
	),
});
