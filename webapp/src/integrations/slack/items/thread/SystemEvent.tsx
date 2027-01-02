import { cn } from "cn";
import { UserPlusIcon, UserMinusIcon } from "lucide-react";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { icon } from "@/integrations/slack/foundations/metrics";
import { MessageActions } from "./MessageActions";
import m from "./message.module.css";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function SystemEvent({
	name,
	action,
	channel,
	time,
	hovered = false,
}: {
	name: string;
	action: "joined" | "left";
	channel: string;
	time: string;
	hovered?: boolean;
}) {
	const Glyph = action === "joined" ? UserPlusIcon : UserMinusIcon;
	return (
		<div className={cn(s.root, s.surface, m.row)} data-hover={hovered}>
			<div className={cn(b.system, hovered && b.hover)}>
				<Glyph aria-hidden size={icon.meta} />
				<div>
					<bdi>{name}</bdi> {action} <bdi>#{channel}</bdi>. <Timestamp time={time} />
				</div>
			</div>
			{hovered && (
				<div className={m.float}>
					<MessageActions system />
				</div>
			)}
		</div>
	);
}
