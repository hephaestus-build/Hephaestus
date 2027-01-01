import { cn } from "cn";
import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Divider } from "@/integrations/slack/components/Divider";
import { External } from "@/integrations/slack/components/External";
import { ChannelHeader, type ChannelDetails } from "./ChannelHeader";

import { SlackHuddle, type HuddleInfo } from "@/integrations/slack/examples/Huddle";
import { SlackFile, type Attachment } from "./File";
import { SlackMessage, type MessageInfo } from "./Message";
import v from "./conversation.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type Entry = { id: string } & (
	| { kind: "day"; label: string }
	| { kind: "unread" }
	| { kind: "message"; message: MessageInfo; attachment?: Attachment }
	| { kind: "huddle"; huddle: HuddleInfo }
);

function ConversationEntry({ entry, register }: { entry: Entry; register: Register }) {
	switch (entry.kind) {
		case "day": {
			return <Divider day={entry.label} />;
		}
		case "unread": {
			return <Divider />;
		}
		case "message": {
			return (
				<SlackMessage message={entry.message} register={register}>
					{entry.attachment && (
						<div className={v.file}>
							<SlackFile item={entry.attachment} register={register} />
						</div>
					)}
				</SlackMessage>
			);
		}
		case "huddle": {
			return <SlackHuddle huddle={entry.huddle} register={register} />;
		}
	}
}

export function SlackConversation({
	channel,
	members,
	tabs,
	entries,
	children,
	register = "native",
}: ChannelDetails & {
	entries: readonly Entry[];
	children?: ReactNode;
}) {
	return (
		<div data-register={register} className={cn(s.root, s.stack, v.view, s.surface)}>
			<ChannelHeader channel={channel} register={register} members={members} tabs={tabs} />
			<div className={v.feed}>
				{entries.map((entry) => (
					<ConversationEntry key={entry.id} entry={entry} register={register} />
				))}
				{(channel.external !== undefined || children !== undefined) && (
					<div className={cn(s.stack, v.composer)}>
						{channel.external !== undefined && <External organization={channel.external} />}
						{children}
					</div>
				)}
			</div>
		</div>
	);
}
