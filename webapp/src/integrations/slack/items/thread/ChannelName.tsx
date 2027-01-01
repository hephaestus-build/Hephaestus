import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { channelState } from "@/integrations/slack/components/states";
import { icon } from "@/integrations/slack/foundations/metrics";
import type { ChannelInfo } from "./Channel";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function ChannelName({
	channel,
	register = "native",
}: {
	channel: ChannelInfo;
	register?: Register;
}) {
	const { visibility, external, name } = channel;
	const type =
		external === undefined ? visibility && channelState[visibility] : channelState.shared;
	return (
		<span className={cn(s.root, p.channel)} data-register={register}>
			{type && (
				<span className={p.glyph}>
					<type.icon size={register === "native" ? icon.heading : icon.inline} />
					<span className="sr-only">{type.label}</span>
				</span>
			)}
			{external !== undefined && visibility === "private" && (
				<span className={p.glyph}>
					<channelState.private.icon size={icon.meta} />
					<span className="sr-only">{channelState.private.label}</span>
				</span>
			)}
			{external !== undefined && visibility === "public" && (
				<span className="sr-only">{channelState.public.label}</span>
			)}
			<bdi>{type ? name.replace(/^#/u, "") : name}</bdi>
		</span>
	);
}
