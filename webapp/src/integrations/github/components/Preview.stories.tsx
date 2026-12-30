import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { previewData } from "@/integrations/github/foundations/examples";
import { Sample } from "@/integrations/github/foundations/Samples";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { referenceExample } from "./example";
import { NativePreview } from "./Preview";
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
export const PullRequest = meta.story({ render: () => <Sample ids={[269]} /> });
export const UnknownState = meta.story({ render: () => <Sample ids={[270]} /> });
export const LongTitle = meta.story({ render: () => <Sample ids={[267]} /> });
export const RightToLeft = meta.story({ render: () => <Sample ids={[268]} /> });
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[269]} register="compact" />,
});
export const PullRequestPreview = meta.story({
	render: () => <NativePreview {...previewData} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Failure")).toBeVisible();
		await expect(canvas.queryByText("Some checks were not successful")).toBeNull();
		await expect(canvas.queryByText("Review required")).toBeNull();
	},
});

export const StateFromServer = meta.story({
	render: () => (
		<NativePreview
			to={{ ...previewData.to, state: { code: "NEW_STATE", name: "State unknown" } }}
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
				...previewData.to,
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
