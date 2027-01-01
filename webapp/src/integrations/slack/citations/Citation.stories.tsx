import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import * as x from "@/integrations/slack/foundations/fixtures";
import { NativeEvidence } from "@/integrations/slack/items/thread/Preview";
import { messageReference } from "@/integrations/slack/items/thread/reference-fixtures";

import { partDocs } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: NativeEvidence,
	args: { ...x.messageTarget },
	subcomponents: { ItemReference },
	parameters: { layout: "padded", docs: partDocs("MessageEvidence") },
});
const inHephaestus = () => <ItemReference {...messageReference("evidence")} />;
export const Default = meta.story({ render: inHephaestus });
export const Light = meta.story({ render: inHephaestus, globals: { theme: "light" } });
export const Dark = meta.story({ render: inHephaestus, globals: { theme: "dark" } });
export const Phone = meta.story({
	render: inHephaestus,
	globals: { viewport: { value: "reflow" } },
});
export const EditedMessage = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Removed = meta.story({
	args: { to: { ...x.messageTarget.to, availability: "REMOVED" } },
});
export const NoExcerpt = meta.story({ args: { facts: undefined } });
export const Deleted = meta.story({
	args: { to: { ...x.messageTarget.to, state: { code: "DELETED", name: "Deleted" } } },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const Reply = meta.story({
	args: x.replyTarget,
	play: async ({ canvas }) => {
		await expect(canvas.getByText(x.teo.name)).toBeVisible();
		await expect(canvas.queryByText(x.iza.name)).toBeNull();
		await expect(canvas.getByText(x.response.text)).toBeVisible();
	},
});
export const ReplyAuthorFirst = meta.story({
	args: {
		to: x.replyTarget.to,
		facts: { ...x.replyTarget.facts, people: [...x.replyTarget.facts.people].reverse() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(x.teo.name)).toBeVisible();
		await expect(canvas.queryByText(x.iza.name)).toBeNull();
	},
});
export const MissingReplyAuthor = meta.story({
	args: {
		to: x.replyTarget.to,
		facts: {
			...x.replyTarget.facts,
			people: [
				...x.messageTarget.facts.people,
				{
					role: { name: "Message author", code: "MESSAGE_AUTHOR" },
					person: { availability: "UNAVAILABLE" },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(x.iza.name)).toBeNull();
		await expect(canvas.getByText(x.response.text)).toBeVisible();
	},
});
export const EmptyExcerpt = meta.story({
	args: { facts: { evidence: { kind: "message", text: "   " } } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Excerpt unavailable")).toBeVisible();
	},
});
