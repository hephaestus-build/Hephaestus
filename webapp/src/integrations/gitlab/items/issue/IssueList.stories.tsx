import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabIssueList } from "./IssueList";

// Show the items and total weight in one board list.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-192" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-192" register="compact" />,
});

export const Empty = meta.story({
	render: () => <GitLabIssueList list={{ title: "Open", items: [] }} register="native" />,
});
