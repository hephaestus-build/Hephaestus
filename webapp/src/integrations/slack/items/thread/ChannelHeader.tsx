import { cn } from "cn";
import { BellIcon, ChevronDownIcon, SearchIcon, StarIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { AvatarStack, type Members } from "@/integrations/slack/components/AvatarStack";
import { ChannelTabs, type ExtraTab } from "@/integrations/slack/examples/ChannelTabs";
import { Huddle, More } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { SlackChannel, type ChannelInfo } from "./Channel";
import v from "./conversation.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ChannelDetails {
	channel: ChannelInfo;
	members?: Members;
	tabs?: readonly ExtraTab[];
	register?: Register;
}
export function ChannelHeader({ channel, members, tabs, register = "native" }: ChannelDetails) {
	const { topic, ...identity } = channel;
	const native = register === "native";
	return (
		<div className={cn(s.root, s.surface, v.header)} data-register={register}>
			<div className={v.title}>
				{native && <StarIcon aria-hidden size={icon.standard} />}
				<SlackChannel channel={identity} register={register} inHeader />
				{topic !== undefined && <span className={v.topic}>{topic}</span>}
				{members && <AvatarStack members={members} overlap small={!native} />}
				{native && (
					<span className={v.actions} aria-hidden>
						<Huddle size={icon.heading} />
						<ChevronDownIcon size={icon.caret} />
						<BellIcon size={icon.standard} />
						<SearchIcon size={icon.standard} />
						<More />
					</span>
				)}
			</div>
			{native && <ChannelTabs extra={tabs} />}
		</div>
	);
}
