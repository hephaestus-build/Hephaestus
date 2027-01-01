import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import * as x from "@/integrations/slack/foundations/fixtures";
import { NativePreview } from "./Preview";
import { messageReference } from "./reference-fixtures";

import { partDocs } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: NativePreview,
	args: { ...x.messageTarget },
	subcomponents: { ItemReference },
	parameters: { layout: "padded", docs: partDocs("MessagePreview") },
});
const inHephaestus = () => <ItemReference {...messageReference("preview")} />;
export const Default = meta.story({ render: inHephaestus });
export const Light = meta.story({ render: inHephaestus, globals: { theme: "light" } });
export const Dark = meta.story({ render: inHephaestus, globals: { theme: "dark" } });
export const Phone = meta.story({
	render: inHephaestus,
	globals: { viewport: { value: "reflow" } },
});
export const EditedMessage = meta.story();
export const NoText = meta.story({ args: { facts: undefined } });
export const Private = meta.story({
	args: {
		to: {
			...x.messageTarget.to,
			place: { ...x.messageTarget.to.place, traits: [{ code: "PRIVATE", name: "Private" }] },
		},
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const ConnectChannel = meta.story({
	args: { to: x.privateConnect, facts: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Private channel").parentElement?.parentElement,
		).toHaveTextContent("maps");
		await expect(canvas.getByText("Slack Connect").parentElement?.parentElement).toHaveTextContent(
			"maps",
		);
		await expect(canvas.queryByText("#maps")).toBeNull();
	},
});
export const ConnectMessage = meta.story({
	args: { to: { ...x.messageTarget.to, place: x.privateConnect } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Private channel").parentElement?.parentElement,
		).toHaveTextContent("maps");
		await expect(
			canvas.getByText("People from outside your organization are in this channel"),
		).toBeVisible();
	},
});
export const SharedWorkspace = meta.story({
	args: {
		to: {
			...x.messageTarget.to,
			place: { ...x.messageTarget.to.place, traits: [{ code: "SHARED", name: "Shared" }] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Slack Connect")).toBeNull();
		await expect(canvas.getByText("#maps")).toBeVisible();
	},
});
export const Reply = meta.story({ args: x.replyTarget });

export const ArchivedPlace = meta.story({
	args: {
		to: {
			...x.messageTarget.to,
			place: { ...x.messageTarget.to.place, state: { code: "ARCHIVED", name: "Archived" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Archived")).toBeVisible();
		await expect(canvas.getByText("#maps")).toBeVisible();
	},
});
