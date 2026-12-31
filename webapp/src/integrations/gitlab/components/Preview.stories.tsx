import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitLabPreview } from "@/integrations/gitlab/components/Preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { preview as sample } from "@/integrations/gitlab/foundations/fixtures";
import { referenceExample } from "@/integrations/gitlab/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";
import { NativePreview } from "./Preview";

const mergeRequestExample = (r: Register) => (
	<GitLabPreview
		to={x.preview.to}
		register={r}
		facts={{
			...x.preview.facts,
			checks: [
				{
					availability: "AVAILABLE",
					origin: x.preview.to.origin,
					id: "1843",
					kind: "scm.pipeline",
					nativeLabel: "#1843",
					title: "Pipeline",
					noun: { one: "pipeline", many: "pipelines" },
					state: { code: "RUNNING", name: "Running" },
				},
			],
		}}
	/>
);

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
	render: () => mergeRequestExample("native"),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request")).toBeVisible();
		await expect(canvas.getByText("harbor/catalog!42")).toBeVisible();
		await expect(canvas.getByText("Open")).toAppearBefore(
			canvas.getByText("Preserve quoted phrases in search"),
		);
		await expect(canvas.getByText("Running")).toBeVisible();
		await expect(canvas.getByText("#1843")).toBeVisible();
	},
});
export const MergeRequestPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => mergeRequestExample("compact"),
});
export const JobFailed = meta.story({
	render: () => <GitLabPreview {...x.preview} register="native" />,
});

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
	},
});

export const DraftTrait = meta.story({
	render: () => <NativePreview to={{ ...sample.to, traits: [{ code: "DRAFT", name: "Draft" }] }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Draft")).toBeVisible();
	},
});
