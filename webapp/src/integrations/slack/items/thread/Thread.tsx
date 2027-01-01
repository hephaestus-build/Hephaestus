import { cn } from "cn";
import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { ThreadHeader } from "./ThreadHeader";
import v from "./conversation.module.css";

import { type MessageInfo, replyCount, SlackMessage } from "./Message";

import s from "@/integrations/slack/foundations/Colors.module.css";

export interface Discussion {
	channel: string;
	root: MessageInfo;
	replies: readonly { id: string; message: MessageInfo }[];
	notifications?: "on" | "off";
}
export function SlackThread({
	thread,
	register = "native",
	children,
}: {
	thread: Discussion;
	register?: Register;
	children?: ReactNode;
}) {
	const { channel, root, replies, notifications } = thread;

	return (
		<div data-register={register} className={cn(s.root, s.stack, s.surface, v.thread)}>
			<ThreadHeader channel={channel} notifications={notifications} />
			<SlackMessage message={root} register={register} />
			{replies.length > 0 && (
				<div className={cn(s.meta, v.divider)}>
					{replyCount(replies.length)}
					<span className={s.rule} />
				</div>
			)}
			{replies.map(({ id, message }) => (
				<SlackMessage key={id} message={message} register={register} />
			))}
			{children !== undefined && <div className={v.composer}>{children}</div>}
		</div>
	);
}
