import { cn } from "cn";
import { AvatarStack, type Members } from "@/integrations/slack/components/AvatarStack";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { Huddle } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface HuddleRecord {
	title: string;
	channel: string;
	members: Members;
	time: string;
	duration: string;
	missed?: boolean;
}
export function HuddleRow({ record }: { record: HuddleRecord }) {
	return (
		<div className={cn(s.root, b.meeting)}>
			<span className={cn(b.square, record.missed === true && s.red)}>
				<Huddle size={icon.feature} />
			</span>
			<div className={s.grow}>
				<b>{record.title}</b>
				<div className={s.meta}>
					{record.missed === true && <span className={s.red}>Missed</span>}
					<bdi>#{record.channel}</bdi> · <Timestamp time={record.time} /> · {record.duration}
				</div>
			</div>
			<AvatarStack members={record.members} overlap />
		</div>
	);
}
