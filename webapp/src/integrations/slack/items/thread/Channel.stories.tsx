import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackChannel } from "./Channel";
import { ChannelName } from "./ChannelName";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackChannel,
	subcomponents: { ChannelName },
	args: { channel: { ...x.maps, mentions: 3 } },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Channel") },
});
export const Default = meta.story();
export const Private = meta.story({
	args: { channel: { name: "route-testing", visibility: "private" } },
});
export const Shared = meta.story({ args: { channel: { ...x.maps, external: "Ridge Transit" } } });
export const PrivateConnect = meta.story({
	args: { channel: { name: "route-testing", visibility: "private", external: true } },
});
export const Archived = meta.story({ args: { channel: { ...x.maps, archived: true } } });
export const NoVisibility = meta.story({ args: { channel: { name: "route-testing" } } });
export const Long = meta.story({
	args: {
		channel: {
			...x.maps,
			name: "transit-accessibility-and-route-planning-for-the-whole-river-district",
		},
	},
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const Name = meta.story({
	args: { channel: x.maps },
	render: (args) => <ChannelName {...args} />,
});

export const PrivateName = meta.story({
	...Name.input,
	args: { channel: { name: "map-maintainers", visibility: "private" } },
});
export const SharedName = meta.story({
	...Name.input,
	args: { channel: { name: "river-routes", external: "Ridge Transit" } },
});
export const PrivateConnectName = meta.story({
	...Name.input,
	args: { channel: { name: "route-testing", visibility: "private", external: true } },
});
export const UnknownName = meta.story({
	...Name.input,
	args: { channel: { name: "route-updates" } },
});
export const LongName = meta.story({
	...Name.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const start = canvas.getByText("Public channel").parentElement;
		const title = canvas.getByText(/transit-accessibility/u);
		await expect(start?.getBoundingClientRect().top).toBeCloseTo(
			title.getBoundingClientRect().top,
			0,
		);
	},
	args: {
		channel: {
			...x.maps,
			name: "transit-accessibility-and-route-planning-for-the-whole-river-district",
		},
	},
});
export const NameReflow = meta.story({ ...Name.input, globals: { viewport: { value: "reflow" } } });
