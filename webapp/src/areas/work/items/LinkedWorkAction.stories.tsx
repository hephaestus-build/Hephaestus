import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { pull } from "@/stories/integrations/examples";
import { LinkedWorkAction } from "./LinkedWorkAction";

const item = { itemId: "9401", work: { reference: pull }, hasLinkedWork: true };
const meta = preview.meta({
	component: LinkedWorkAction,
	args: { item },
	decorators: [
		(Story) => (
			<WorkWorkspace value="acme">
				<Story />
			</WorkWorkspace>
		),
	],
	parameters: { layout: "centered" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")[0]?.closest("[data-agent-hidden]")).not.toBeNull();
		const link = canvas.getByRole("link", { name: /^Linked work for Save the last stop #18/u });
		await expect(link).toHaveAttribute("href", expect.stringContaining("9401"));
	},
});

export const Empty = meta.story({
	args: { item: { ...item, hasLinkedWork: false } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const MissingItem = meta.story({
	args: { item: { ...item, itemId: null } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Unavailable = meta.story({
	args: { item: { ...item, work: { reference: { availability: "UNAVAILABLE" } } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
