import { cn } from "cn";
import type { SlackChannelCandidate } from "@/api/types.gen";
import type { Register } from "@/integrations/define-integration";
import { Counter } from "@/integrations/slack/components/Counter";
import { External } from "@/integrations/slack/components/External";
import { icon } from "@/integrations/slack/foundations/metrics";
import { ChannelName } from "./ChannelName";

import { channelState } from "@/integrations/slack/components/states";
import c from "./channel.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ChannelInfo {
	name: string;
	visibility?: "public" | "private";
	archived?: boolean;
	/** A known partner name, or true when Slack confirms external access without a name. */
	external?: string | true;
	mentions?: number;
	topic?: string;
}
export function channelInfo({
	channelName,
	privateChannel,
	archived,
}: Pick<SlackChannelCandidate, "channelName" | "privateChannel" | "archived">): ChannelInfo {
	const visibility = privateChannel === true ? "private" : "public";
	return {
		name: channelName,
		visibility: privateChannel === undefined ? undefined : visibility,
		archived,
	};
}

export function SlackChannel({
	channel,
	register = "native",
	inHeader = false,
}: {
	channel: ChannelInfo;
	register?: Register;
	inHeader?: boolean;
}) {
	const { external, archived, mentions, topic } = channel;
	return (
		<div data-register={register} className={cn(s.root, c.channel)}>
			<div className={s.row}>
				<ChannelName channel={channel} register={register} />
				{archived === true && (
					<span className={s.meta}>
						<channelState.archived.icon size={icon.meta} aria-hidden />
						{channelState.archived.label}
					</span>
				)}
				{mentions !== undefined && <Counter count={mentions} />}
			</div>
			{topic !== undefined && <div className={s.meta}>{topic}</div>}
			{external !== undefined && !inHeader && <External organization={external} />}
		</div>
	);
}
