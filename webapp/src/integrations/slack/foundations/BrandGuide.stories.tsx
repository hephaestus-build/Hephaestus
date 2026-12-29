import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { Brand } from "./Brand";
import b from "./Brand.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const meta = preview.meta({
	component: Brand,
	args: { height: 36 },

	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Use the horizontal Slack logo to identify the service. Keep the four colors and the proportions of the symbol and name.",
			},
		},
	},
});
export const Default = meta.story();
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { height: 22 },
});

export const ClearSpace = meta.story({
	render: (args) => (
		<div className={d.page}>
			<p>
				Leave at least one full pill length clear on every side of the logo. The dashed line marks
				that space.
			</p>
			<div className={b.clearance} style={{ "--sl-height": `${args.height}px` }}>
				<Brand {...args} />
			</div>
			<div className={d.bar}>
				<InlineLink href={sources.brand} external tone="prose">
					Slack media kit
				</InlineLink>
				<InlineLink href="https://slack.com/terms-of-service/slack-brand" external tone="prose">
					Slack brand terms
				</InlineLink>
			</div>
		</div>
	),
});
