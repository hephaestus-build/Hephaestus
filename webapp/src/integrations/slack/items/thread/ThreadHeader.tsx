import { cn } from "cn";
import { BellIcon, BellOffIcon, XIcon } from "lucide-react";
import { messageState } from "@/integrations/slack/components/states";
import { More } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import v from "./conversation.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function ThreadHeader({
	channel,
	notifications,
}: {
	channel: string;
	notifications?: "on" | "off";
}) {
	const Bell = notifications === "on" ? BellIcon : BellOffIcon;
	return (
		<div className={cn(s.root, v.threadHead)}>
			<div className={s.grow}>
				<b>{messageState.thread.label}</b>
				<div className={s.meta}>#{channel}</div>
			</div>
			{notifications && (
				<span className={s.meta}>
					<Bell size={icon.meta} aria-hidden /> Notifications {notifications}
				</span>
			)}
			<span className={s.line} aria-hidden>
				<More />
				<XIcon size={icon.heading} />
			</span>
		</div>
	);
}
