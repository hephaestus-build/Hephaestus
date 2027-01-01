import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { GitHubReference } from "./Reference";
import { referenceExample } from "./reference-fixtures";
/** Use a short link to identify a pull request in a sentence. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("short"),
	argTypes: { level: { control: false } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm wrap-anywhere">
			See <ItemReference {...args} /> for the last stop on this route.
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute(
			"href",
			"https://git.example.org/atlas/web/pull/18",
		);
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
export const CrossRepository = meta.story({ render: () => <Sample ids={[212]} /> });
export const LocalNumber = meta.story({ render: () => <Sample ids={[210, 211]} /> });
export const Commit = meta.story({ render: () => <Sample ids={[213, 214]} /> });
export const Repository = meta.story({ render: () => <Sample ids={[215, 216]} /> });
export const BranchAndTag = meta.story({ render: () => <Sample ids={[217, 218]} /> });

export const Lines = meta.story({ render: () => <Sample ids={[221, 227]} /> });
export const Ambiguous = meta.story({ render: () => <Sample ids={[222]} /> });
export const Unavailable = meta.story({ render: () => <Sample ids={[223]} /> });
export const Deleted = meta.story({ render: () => <Sample ids={[224]} /> });
export const RelatedWork = meta.story({ render: () => <Sample ids={[225, 226]} /> });
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[212]} register="compact" />,
});
export const UnavailableReference = meta.story({
	render: () => (
		<GitHubReference place={{ kind: "unavailable" }} href="https://git.harbor.example/private" />
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reference unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
