import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Divider } from "@/integrations/slack/components/Divider";
import {
	ChannelHeader,
	type ChannelDetails,
} from "@/integrations/slack/items/thread/ChannelHeader";
import { SlackComposer } from "@/integrations/slack/items/thread/Composer";
import { SlackMessage, type PostedMessage } from "@/integrations/slack/items/thread/Message";
import { SystemEvent } from "@/integrations/slack/items/thread/SystemEvent";
import { SlackThread, type Discussion } from "@/integrations/slack/items/thread/Thread";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface SplitConversation extends ChannelDetails {
	day: string;
	joined?: { name: string; time: string };
	root: PostedMessage;
	followUp: PostedMessage;
	thread: Discussion;
}
export function SplitView({
	conversation,
	register = "native",
}: {
	conversation: SplitConversation;
	register?: Register;
}) {
	const { channel, members, tabs, day, joined, root, followUp, thread } = conversation;
	return (
		<div data-register={register} className={cn(s.root, s.surface, v.split)}>
			<ChannelHeader channel={channel} tabs={tabs} members={members} register={register} />
			<div className={v.panes}>
				<section aria-label="Channel messages" className={v.messages}>
					<Divider day={day} />
					{joined && (
						<SystemEvent
							name={joined.name}
							channel={channel.name}
							action="joined"
							time={joined.time}
						/>
					)}
					<SlackMessage message={{ ...root, selectedThread: true }} register={register} />
					<Divider />
					<SlackMessage message={followUp} register={register} />
					<div className={v.entry}>
						<SlackComposer draft={{ kind: "message", channel: channel.name }} register={register} />
					</div>
				</section>
				<SlackThread thread={thread} register={register}>
					<SlackComposer
						draft={{ kind: "reply", channel: channel.name, broadcast: false }}
						register={register}
					/>
				</SlackThread>
			</div>
		</div>
	);
}
