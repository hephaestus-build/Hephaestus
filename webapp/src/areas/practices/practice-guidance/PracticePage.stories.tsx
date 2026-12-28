import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";

import { PracticePage } from "./PracticePage";

import { guide, guideTitle as name } from "@/stories/practice-guide-example";

const tabs = (
	<LineTabsRail render={<nav aria-label="Practice" />}>
		<div className="flex flex-wrap gap-4">
			<LineTabsLink aria-current="page" href="#guide">
				Guide
			</LineTabsLink>
			<LineTabsLink href="#feedback">Your feedback</LineTabsLink>
		</div>
	</LineTabsRail>
);
const adminTabs = (
	<LineTabsRail render={<nav aria-label="Practice" />}>
		<div className="flex flex-wrap gap-4">
			<LineTabsLink aria-current="page" href="#guide">
				Guide
			</LineTabsLink>
			<LineTabsLink href="#feedback">Your feedback</LineTabsLink>
			<LineTabsLink href="#workflow">Workflow</LineTabsLink>
			<LineTabsLink href="#tests">Tests</LineTabsLink>
			<LineTabsLink href="#versions">Versions</LineTabsLink>
		</div>
	</LineTabsRail>
);
const meta = preview.meta({
	component: PracticePage,
	parameters: { layout: "padded" },
	args: {
		back: (
			<PageBackLink render={<a href="/w/orbit/practices?view=workspace" />}>
				Back to Practices
			</PageBackLink>
		),
		state: { status: "ready", name, tabs, content: guide },
	},
});

export const MemberGuide = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Workflow" })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Your latest work" })).toBeVisible();
	},
});

const onCompare = fn();
export const WaitingVersion = meta.story({
	args: {
		state: {
			status: "ready",
			name: "Describe what changed and why",
			tabs: adminTabs,
			actions: (
				<Button variant="outline" render={<a href="/w/orbit/practices/214/manage" />}>
					Manage
				</Button>
			),
			adminFacts: (
				<p className="text-sm">
					In use <strong>Version 7</strong> · Sending <strong>Workspace default</strong>
				</p>
			),
			nextStep: <Button onClick={onCompare}>Compare versions</Button>,
			content: (
				<Section title="What good looks like">
					<p className="text-sm">Describe the change and explain why it is needed.</p>
				</Section>
			),
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare versions" }));
		await expect(onCompare).toHaveBeenCalledOnce();
	},
});

export const WaitingVersionPhone = WaitingVersion.extend({
	globals: { viewport: { value: "phone390" } },
});

export const NewPractice = meta.story({
	args: {
		state: {
			status: "ready",
			name: "Include tests with the change",
			tabs: adminTabs,
			adminFacts: (
				<p className="text-sm">
					In use <strong>Version 1</strong> · Sending <strong>Not sending yet</strong>
				</p>
			),
			nextStep: <Button>Start sending</Button>,
			content: (
				<Section title="What good looks like">
					<p className="text-sm">Test the new behavior in the same change.</p>
				</Section>
			),
		},
	},
	globals: { theme: "dark", viewport: { value: "phone390" } },
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadError = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
