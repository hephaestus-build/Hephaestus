import { cn } from "cn";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ren, sol, ivy, lea } from "@/integrations/figma/foundations/fixtures";
import { Avatar } from "@/integrations/figma/items/board/Collaboration";
import s from "@/integrations/figma/foundations/tokens.module.css";

const meta = preview.meta({
	component: Avatar,
	parameters: { layout: "padded" },
	decorators: [caption("Avatar")],
	args: { person: lea },
	render: (args) => (
		<span className={cn(s.root, s.inline)}>
			<Avatar {...args} />
			{args.person.name}
		</span>
	),
});
export const Default = meta.story({});
export const Violet = meta.story({ args: { person: sol } });
export const Orange = meta.story({ args: { person: { name: "Mina", color: "orange" } } });
export const Pink = meta.story({ args: { person: ivy } });
export const Blue = meta.story({ args: { person: ren } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
