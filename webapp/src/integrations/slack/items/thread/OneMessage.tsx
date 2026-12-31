import type { ReactElement } from "react";
import type { SlackThread } from "@/api/types.gen";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { ThreadMessages } from "./ThreadMessages";
import { WholeThread } from "./WholeThread";

/** One message apart from its thread. A message far back in a long thread first loads. */
export function OneMessage({
	thread,
	itemId,
	id,
	review,
}: {
	thread: SlackThread;
	itemId: string;
	id: string;
	review?: ReactElement;
}) {
	return (
		<WholeThread thread={thread} itemId={itemId}>
			{({ messages }, earlier) => {
				const message = messages.find((each) => each.id === id);
				if (message) {
					return (
						<ThreadMessages
							// One message says nothing about the rest of its thread.
							thread={{ messages: [message], incomplete: false, hasEarlier: false }}
							review={review}
						/>
					);
				}
				return earlier?.hasMore === true ? (
					<LoadMore {...earlier} items="earlier replies" />
				) : (
					<p className="text-sm text-muted-foreground">This message is not in the thread</p>
				);
			}}
		</WholeThread>
	);
}
