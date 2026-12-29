import preview from "#.storybook/preview";
import { Job, Pipeline, Branch } from "@/integrations/gitlab/foundations/glyphs";
import { preview as sample } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { adapter } from "@/integrations/gitlab/integration";
import { ci } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { NativePreview } from "./Preview";

import { expect } from "storybook/test";

import { referenceExample } from "@/integrations/gitlab/foundations/Lifecycle/reference-example";
import { ItemReference } from "@/integrations/items/ItemReference";

/** Preview a GitLab merge request without leaving the current page. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("preview"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

export const MergeRequest = meta.story({
	render: () => <GuideSample id="GL-231" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request")).toBeVisible();
		await expect(canvas.getByText("harbor/catalog!42")).toBeVisible();
		await expect(canvas.getByText("Open")).toAppearBefore(
			canvas.getByText("Preserve quoted phrases in search"),
		);
		await expect(canvas.getByText("Running")).toBeVisible();
		await expect(canvas.getByText("#1843")).toBeVisible();
		await expect(adapter.kind("branch")).toBe(Branch);
		await expect(adapter.kind("scm.pipeline")).toBe(Pipeline);
		await expect(adapter.kind("check")).toBe(Job);
		await expect(adapter.state("scm.pipeline", "RUNNING")).toBe(ci.running);
		await expect(adapter.state("check", "running")).toBe(ci.running);
		await expect(adapter.state("scm.check", "not_yet_known")).toBeUndefined();
	},
});
export const MergeRequestPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-231" register="compact" />,
});
export const JobFailed = meta.story({ render: () => <GuideSample id="GL-214" /> });

export const ConfidentialTask = meta.story({
	render: () => (
		<NativePreview
			to={{
				...sample.to,
				kind: "scm.task",
				nativeLabel: "#89",
				title: "Test spaces before a quote",
				noun: { one: "task", many: "tasks" },
				traits: [{ code: "CONFIDENTIAL", name: "Confidential" }],
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("harbor/catalog#89")).toBeVisible();
		await expect(canvas.getByText("Confidential")).toBeVisible();
		await expect(adapter.state("scm.task", "OPEN")?.icon).toBe(adapter.kind("scm.task"));
		await expect(adapter.state("scm.task", "MERGED")).toBeUndefined();
		await expect(adapter.state("scm.discussion", "RESOLVED")?.label).toBe("Resolved");
	},
});

export const DraftTrait = meta.story({
	render: () => <NativePreview to={{ ...sample.to, traits: [{ code: "DRAFT", name: "Draft" }] }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Draft")).toBeVisible();
	},
});
