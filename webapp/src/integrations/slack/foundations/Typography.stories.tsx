import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { Code } from "@/integrations/slack/components/Code";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { report, discussion } from "@/integrations/slack/foundations/Lifecycle/examples";
import { Mention } from "@/integrations/slack/items/thread/Mention";
import { SlackMessage } from "@/integrations/slack/items/thread/Message";
import { Pair } from "./ThemePair";
import s from "./Colors.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const type = [
	["title", 18, 700, "Channel", "Saved stops"],
	["subhead", 17, 400, "Activity", "Mention in #maps"],
	["body", 15, 700, "Author", "Iza Mora"],
	["body", 15, 400, "Message", "Which stops did you save?"],
	["detail", 13, 700, "Replies", "4 replies"],
	["caption", 12, 400, "Time", "9:02 AM"],
	["app-label", 10, 700, "App badge", "APP"],
] as const;

function Typography() {
	return (
		<div className={d.page}>
			<p>
				Lato approximates Slack’s interface font. The body uses a 22.5 px line height. Compact rows
				use the Hephaestus font. The labels show size in pixels and weight.
			</p>
			<Pair>
				<dl className={d.scale}>
					{type.map(([token, size, weight, label, text]) => (
						<div key={label}>
							<dt>
								{label} · {size} / {weight}
							</dt>
							<dd
								className={d.type}
								style={{ "--sl-size": `var(--sl-type-${token})`, "--sl-weight": weight }}
							>
								{text}
							</dd>
						</div>
					))}
				</dl>
				<p>
					<Mention text="@Teo Bell" /> Can you check <Code text="route.stops" />?
				</p>
				<Code block text="const stops = await loadStops(route.id)" />
			</Pair>
			<InlineLink href={sources.display} external tone="prose">
				Message display
			</InlineLink>
		</div>
	);
}
function WordsAndTimeExample() {
	return (
		<div className={d.page}>
			<p>
				In a channel, the day divider supplies the date. In a thread, include the date on the parent
				and each reply. Keep the original send time after an edit and put “(edited)” after the text.
			</p>
			<Pair>
				<dl className={d.scale}>
					<div>
						<dt>Channel</dt>
						<dd>
							<Timestamp time={report.time} />
						</dd>
					</div>
					<div>
						<dt>Thread</dt>
						<dd>
							<Timestamp time={discussion.root.time} />
						</dd>
					</div>
					<div>
						<dt>Count</dt>
						<dd className={s.blue}>1 reply · 4 replies</dd>
					</div>
				</dl>
				<SlackMessage message={discussion.root} />
			</Pair>
			<p>
				Slack can return a reaction total with only some of the names. Keep the total even when the
				list is incomplete.
			</p>
			<InlineLink href={sources.count} external tone="prose">
				Reaction counts
			</InlineLink>
		</div>
	);
}
const meta = preview.meta({
	component: Typography,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Slack uses size and weight to separate a sender’s name, the message and its timestamp.",
			},
		},
	},
});
export const Default = meta.story();
export const WordsAndTime = meta.story({ render: () => <WordsAndTimeExample /> });
