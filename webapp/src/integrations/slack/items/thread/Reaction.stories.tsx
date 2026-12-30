import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackReactions, ReactionDetail } from "./Message";
import { ReactionPill } from "./Reaction";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackReactions,
	subcomponents: { ReactionPill, ReactionDetail },
	args: { items: x.broadcast.reactions },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Reaction") },
});
export const Default = meta.story();
export const Empty = meta.story({ args: { items: [] } });
export const Selected = meta.story({
	args: { items: [x.watching] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Add reaction" })).toBeVisible();
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const InvalidCount = meta.story({
	args: { items: [{ ...x.watching, count: 0.5 }] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("img", { name: "Add reaction" })).toBeNull();
	},
});

export const Pill = meta.story({
	parameters: { layout: "centered" },
	render: () => <ReactionPill reaction={x.watching} />,
	play: async ({ canvas }) => {
		const emoji = canvas.getByRole("img", { name: "eyes" });
		const pill = emoji.parentElement;
		await expect(emoji.scrollWidth).toBeLessThanOrEqual(emoji.clientWidth);
		await expect(pill?.getBoundingClientRect().width).toBeCloseTo(43, 0);
		await expect(pill?.getBoundingClientRect().height).toBeCloseTo(24, 0);
	},
});

export const Other = meta.story({
	parameters: { layout: "centered" },
	render: () => <ReactionPill reaction={{ emoji: x.emoji.eyes, count: 2 }} />,
});
export const Custom = meta.story({
	parameters: { layout: "centered" },
	render: () => <ReactionPill reaction={{ emoji: x.emoji.tram, count: 4 }} />,
});
export const Many = meta.story({
	parameters: { layout: "centered" },
	globals: { viewport: { value: "reflow" } },
	render: () => <ReactionPill reaction={{ emoji: x.emoji.plus, count: 1234 }} />,
});
export const Removed = meta.story({
	parameters: { layout: "centered" },
	render: () => <ReactionPill reaction={{ emoji: x.emoji.heart, count: 0 }} />,
});
const partial = { emoji: x.emoji.eyes, count: 12 };
export const Details = meta.story({
	render: ({ register }) => (
		<ReactionDetail reaction={partial} register={register} names={[x.iza.name, x.nori.name]} />
	),
});
export const NoNames = meta.story({
	render: ({ register }) => <ReactionDetail reaction={partial} register={register} names={[]} />,
});
export const AllNames = meta.story({
	render: ({ register }) => (
		<ReactionDetail
			reaction={x.watching}
			register={register}
			names={[x.iza.name, x.teo.name, x.nori.name]}
		/>
	),
});
export const DetailsReflow = meta.story({
	...Details.input,
	globals: { viewport: { value: "reflow" } },
});
