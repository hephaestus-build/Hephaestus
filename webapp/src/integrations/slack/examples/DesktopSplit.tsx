import { cn } from "cn";
import type { ChannelDetails } from "@/integrations/slack/items/thread/ChannelHeader";
import { SlackComposer } from "@/integrations/slack/items/thread/Composer";
import { type Entry, SlackConversation } from "@/integrations/slack/items/thread/Conversation";
import { type Discussion, SlackThread } from "@/integrations/slack/items/thread/Thread";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";
import c from "@/integrations/slack/items/thread/conversation.module.css";

export function DesktopSplit({
	channel,
	members,
	tabs,
	entries,
	thread,
	register = "native",
}: ChannelDetails & { entries: readonly Entry[]; thread: Discussion }) {
	return (
		<div data-register={register} className={cn(s.root, s.surface, v.split)}>
			<div className={cn(v.panes, c.desktop)}>
				<section aria-label="Channel history">
					<SlackConversation
						channel={channel}
						members={members}
						tabs={tabs}
						entries={entries}
						register={register}
					>
						<SlackComposer register={register} draft={{ kind: "message", channel: channel.name }} />
					</SlackConversation>
				</section>
				<section aria-label="Thread replies">
					<SlackThread thread={thread} register={register}>
						<SlackComposer
							draft={{ kind: "reply", broadcast: false, channel: thread.channel }}
							register={register}
						/>
					</SlackThread>
				</section>
			</div>
		</div>
	);
}
