import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as f from "@/integrations/github/foundations/fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { NativePreview } from "./Preview";
import { referenceExample } from "./reference-fixtures";

const pullRequestExample = (r: Register) => <NativePreview register={r} {...f.previewData} />;

/** Check the pull request and its latest results before you open it. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("preview"),
	argTypes: { level: { control: false } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm wrap-anywhere">
			<ItemReference {...args} />
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Save the last stop")).toBeVisible();
		await expect(await canvas.findByText("Merged")).toBeVisible();
	},
});
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const PullRequest = meta.story({ render: () => pullRequestExample("native") });
export const UnknownState = meta.story({
	render: () => (
		<NativePreview
			to={{ ...f.previewData.to, state: { code: "NEW_STATE", name: "State unknown" } }}
		/>
	),
});
export const LongTitle = meta.story({
	render: () => (
		<NativePreview
			{...f.previewData}
			to={{
				...f.previewData.to,
				title:
					"Show the overnight sailing at the correct pier when HarborNorthInterchangeDepartureBoardConfiguration changes just before midnight",
			}}
		/>
	),
});
export const RightToLeft = meta.story({
	render: () => (
		<div dir="rtl">
			<NativePreview
				{...f.previewData}
				to={{ ...f.previewData.to, title: "لا تظهر رحلة العبّارة بعد منتصف الليل" }}
			/>
		</div>
	),
});
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => pullRequestExample("compact"),
});
export const PullRequestPreview = meta.story({
	render: () => <NativePreview {...f.previewData} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Failure")).toBeVisible();
		await expect(canvas.queryByText("Checks failing")).toBeNull();
		await expect(canvas.queryByText("Review required")).toBeNull();
	},
});

export const StateFromServer = meta.story({
	render: () => (
		<NativePreview
			to={{ ...f.previewData.to, state: { code: "NEW_STATE", name: "State unknown" } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("State unknown")).toBeVisible();
		await expect(canvas.queryByText("Open")).toBeNull();
	},
});

export const HiddenPlace = meta.story({
	render: () => (
		<NativePreview
			to={{
				...f.previewData.to,
				place: { availability: "UNAVAILABLE" },
				path: "harbor-notes/private",
			}}
			facts={{ checks: [{ availability: "UNAVAILABLE" }] }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("harbor-notes/private")).toBeNull();
		await expect(canvas.getByText("Unavailable")).toBeVisible();
	},
});
