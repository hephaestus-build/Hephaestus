import { cn } from "cn";
import preview from "#.storybook/preview";
import { Button } from "@/integrations/slack/components/Button";
import { root } from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackMessage } from "@/integrations/slack/items/thread/Message";
import { MessageRow } from "@/integrations/slack/items/thread/MessageRow";
import { Pair } from "./ThemePair";
import s from "./Colors.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const spacing = [
	[2, "Mention inset"],
	[4, "Reply photos"],
	[7, "Reply count"],
	[8, "After a portrait"],
	[12, "Composer inset"],
	[16, "Message inset"],
	[20, "Channel composer"],
	[24, "Modal footer"],
] as const;
const radii = [
	[2, "Mention"],
	[3, "Inline code"],
	[4, "Code block"],
	[6, "Button"],
	[8, "Portrait"],
	[12, "Message field"],
	["Full", "Reaction"],
] as const;

function SpacingAndShape() {
	return (
		<div className={d.page}>
			<p>
				The message text, reactions and replies start 60 px from the edge. Allow 16 px before the 36
				px portrait and 8 px after it. Reply portraits measure 24 px.
			</p>
			<div className={d.compare}>
				<div className={cn(s.root, s.surface, d.sample)}>
					<SlackMessage message={root} />
					<div className={d.measure}>
						<span>16</span>
						<span>36</span>
						<span>8</span>
						<b>Text starts at 60 px</b>
					</div>
				</div>
				<dl className={cn(s.root, s.surface, d.sample, d.scale)}>
					{spacing.map(([step, name]) => (
						<div key={step}>
							<dt>{name}</dt>
							<dd className={s.line}>
								<span className={d.space} style={{ "--sl-width": `var(--sl-space-${step})` }} />
								{step} px
							</dd>
						</div>
					))}
				</dl>
			</div>
		</div>
	);
}
function BordersAndRadiusExample() {
	return (
		<div className={d.page}>
			<p>
				Use a 1 px outline for fields and code. Use a 2 px outline with a 3 px offset to mark
				keyboard focus. The corner sizes below are estimates.
			</p>
			<Pair>
				<div className={d.shapes}>
					{radii.map(([amount, name]) => (
						<div key={name}>
							<span
								className={d.corner}
								style={{
									"--sl-rounding":
										amount === "Full" ? "var(--sl-round)" : `var(--sl-radius-${amount})`,
								}}
							/>
							<span>{name}</span>
							<small>{amount === "Full" ? amount : `${amount} px`}</small>
						</div>
					))}
				</div>
				<div className={d.tokens}>
					<Button label="Cancel" />
					<Button label="Save" state="focus" variant="primary" />
					<Button label="Discard" variant="danger" />
				</div>
			</Pair>
		</div>
	);
}
function ElevationExample() {
	return (
		<div className={d.page}>
			<p>
				A message sits on the channel surface. The action strip floats above its upper edge. Its six
				icons occupy 32 px each. The 42 px strip casts a shallow shadow.
			</p>
			<Pair>
				<MessageRow message={root} hovered />
				<div className={d.layers}>
					<span>Message</span>
					<span>Actions</span>
					<span>Menu</span>
				</div>
			</Pair>
		</div>
	);
}
function MotionExample() {
	return (
		<div className={d.page}>
			<p>
				The progress indicator turns once per second while a form sends. With reduced motion, the
				indicator stays still and the label still says what is happening. These examples are
				read-only.
			</p>
			<Pair>
				<div className={d.tokens}>
					<Button label="Submit" />
					<Button label="Sending" variant="primary" state="loading" />
					<Button label="Sent" state="disabled" />
				</div>
			</Pair>
		</div>
	);
}
const meta = preview.meta({
	component: SpacingAndShape,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"The message grid aligns the sender, content and replies. Borders, shadows and motion distinguish the available actions.",
			},
		},
	},
});
export const Default = meta.story();
export const BordersAndRadius = meta.story({ render: () => <BordersAndRadiusExample /> });
export const Elevation = meta.story({ render: () => <ElevationExample /> });
export const Motion = meta.story({ render: () => <MotionExample /> });
