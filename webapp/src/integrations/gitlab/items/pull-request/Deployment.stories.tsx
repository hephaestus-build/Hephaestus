import preview from "#.storybook/preview";
import { deployment } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabDeployment } from "./Deployment";

// Identify who deployed which commit.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-189" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-189" register="compact" />,
});

export const Created = meta.story({
	render: () => <GitLabDeployment register="native" entry={{ ...deployment, result: "created" }} />,
});
export const Running = meta.story({
	render: () => <GitLabDeployment register="native" entry={{ ...deployment, result: "running" }} />,
});
export const Failed = meta.story({
	render: () => <GitLabDeployment register="native" entry={{ ...deployment, result: "failed" }} />,
});
export const Canceled = meta.story({
	render: () => (
		<GitLabDeployment register="native" entry={{ ...deployment, result: "canceled" }} />
	),
});
export const Blocked = meta.story({
	render: () => <GitLabDeployment register="native" entry={{ ...deployment, result: "blocked" }} />,
});
