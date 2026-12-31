import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { GitLabAvatar } from "./Identity";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const avatarExample = (r: Register) => (
	<span className={cn(css.base, css.row)}>
		{[x.nia, x.remy, x.sol].map((actor) => (
			<GitLabAvatar
				key={actor.handle}
				actor={actor}
				size={r === "native" ? glSize.profile : glSize.icon}
			/>
		))}
	</span>
);

// Identify a person or a group beside a name.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => avatarExample("native"),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Nia Vale" })).toHaveTextContent("NV");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => avatarExample("native"),
});
export const Group = meta.story({
	render: () => <GitLabAvatar actor={{ name: "Search", handle: "harbor/search", type: "group" }} />,
});
export const Bot = meta.story({ render: () => <GitLabAvatar actor={x.bot} /> });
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
