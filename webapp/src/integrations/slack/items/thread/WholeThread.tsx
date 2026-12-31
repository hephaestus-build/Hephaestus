import { use, type ReactElement } from "react";
import type { SlackThread } from "@/api/types.gen";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { EarlierMessages, type EarlierReplies } from "@/integrations/items/EarlierMessages";
import { hasText } from "@/lib/text";
import type { ShownThread } from "./thread-facts";

/** A long thread opens with its first message and its newest ones. The replies between them load here. */
export function WholeThread({
	thread,
	itemId,
	children,
}: {
	thread: SlackThread;
	itemId: string;
	children: (shown: ShownThread, earlier?: EarlierReplies) => ReactElement;
}) {
	const workspaceSlug = use(WorkWorkspace);
	const Earlier = use(EarlierMessages);
	const { messages, earlier: cursor, incomplete } = thread;
	if (!hasText(cursor) || !Earlier || !hasText(workspaceSlug)) {
		return children({ messages, incomplete, hasEarlier: hasText(cursor) });
	}
	const start = messages[0]?.reply === false ? 1 : 0;
	return (
		<Earlier key={cursor} workspaceSlug={workspaceSlug} itemId={itemId} cursor={cursor}>
			{(earlier) =>
				children(
					{
						messages: [...messages.slice(0, start), ...earlier.replies, ...messages.slice(start)],
						incomplete,
						hasEarlier: earlier.hasMore,
					},
					earlier,
				)
			}
		</Earlier>
	);
}
