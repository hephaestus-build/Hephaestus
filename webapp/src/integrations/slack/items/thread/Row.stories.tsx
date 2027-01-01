import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import * as x from "@/integrations/slack/foundations/fixtures";
import { messageReference } from "./reference-fixtures";

import { partDocs } from "@/integrations/slack/foundations/Lifecycle/notes";
import { MessageRow } from "./MessageRow";

const meta = preview.meta({
	component: MessageRow,
	args: { message: x.root, register: "native" },
	subcomponents: { ItemReference },
	parameters: { layout: "padded", docs: partDocs("MessageRow") },
});
const inHephaestus = () => <ItemReference {...messageReference("rich")} />;
export const Default = meta.story({ render: inHephaestus });
export const Light = meta.story({ render: inHephaestus, globals: { theme: "light" } });
export const Dark = meta.story({ render: inHephaestus, globals: { theme: "dark" } });
export const Phone = meta.story({
	render: inHephaestus,
	globals: { viewport: { value: "reflow" } },
});
export const ChannelMessage = meta.story();
export const Hover = meta.story({ args: { hovered: true } });
export const Selected = meta.story({
	args: { message: { ...x.root, selectedThread: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Selected thread").parentElement).toHaveTextContent(x.corrected);
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({
	args: { hovered: true },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const strip = canvas.getByRole("img", { name: /More actions/u });
		const byline = canvas.getByText(x.iza.name, { selector: "bdi" });
		const { bottom, left } = strip.getBoundingClientRect();
		const { top, right } = byline.getBoundingClientRect();
		await expect(bottom <= top || left >= right).toBe(true);
	},
});
