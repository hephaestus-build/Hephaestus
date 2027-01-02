import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabAvatar } from "./Identity";

// Identify a person or a group beside a name.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-136" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Nia Vale" })).toHaveTextContent("NV");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-136" />,
});
export const Group = meta.story({ render: () => <GuideSample id="GL-21" /> });
export const Bot = meta.story({ render: () => <GuideSample id="GL-134" /> });
export const Reviewer = meta.story({
	render: () => <GitLabAvatar actor={{ name: "Willa West", handle: "willa" }} />,
	play: async ({ canvas }) => {
		const face = canvas.getByRole("img", { name: "Willa West" });
		await expect(face).toHaveTextContent("WW");
		await face.ownerDocument.fonts.ready;
		const letters = face.ownerDocument.createRange();
		letters.selectNodeContents(face);
		await expect(letters.getBoundingClientRect().width).toBeLessThanOrEqual(face.clientWidth);
	},
});
