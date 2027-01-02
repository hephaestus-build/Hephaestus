import type { InputController } from "@ui-sdk/core/input";

import { Marker, MarkerContent } from "@/components/ui/marker";

import { ConversationComposer } from "./ConversationComposer";
import { ConversationMessage } from "./ConversationMessage";
import { ConversationTimeline } from "./ConversationTimeline";
import { ConversationTimelineSkeleton } from "./ConversationTimelineSkeleton";
import { ThreadGone } from "./ThreadPanel";
import { liveTurnOf } from "./timeline-rows";
import { useConversationActions, useConversationThread } from "./use-conversation";
import { useDeveloper } from "./use-developer";

export interface ThreadConversationContainerProps {
	workspaceSlug: string;
	/** Another conversation than the main one. */
	room?: string;
	/** The name of the workspace, for the AI disclosure. Left out where the reader's list does not hold it. */
	workspaceName?: string;
	/** Whether the reader can ask here. Without it, there is no composer and no way to ask again. */
	canAsk: boolean;
	parentEntryId: string;
	livePaused: boolean;
	/** The thread opened to reply in, so its composer takes focus. */
	focusComposer: boolean;
	replyController?: InputController;
	jumpTo?: string;
}

export function ThreadConversationContainer({
	workspaceSlug,
	room,
	workspaceName,
	parentEntryId,
	canAsk,
	livePaused,
	focusComposer,
	replyController,
	jumpTo,
}: ThreadConversationContainerProps) {
	const developer = useDeveloper();
	const thread = useConversationThread(workspaceSlug, parentEntryId, room);
	const actions = useConversationActions(workspaceSlug, room);
	switch (thread.status) {
		case "loading": {
			return <ConversationTimelineSkeleton rows={2} label="Loading the thread…" />;
		}
		case "missing": {
			return <ThreadGone />;
		}
		case "error": {
			return (
				<ConversationTimeline
					label="Thread"
					workspaceSlug={workspaceSlug}
					workspaceName={workspaceName}
					state={thread}
					developer={developer}
					livePaused={livePaused}
				/>
			);
		}
		case "ready": {
			const { parent, timeline } = thread;
			const stoppable = liveTurnOf(timeline.turns)?.id;
			const replies = parent.thread?.replyCount ?? 0;
			// The server refuses a reply to a deleted message. Its thread stays to read, rate and delete
			// in, and a running answer keeps Stop on its own line.
			const canAskHere = canAsk && !parent.deleted;
			return (
				<ConversationTimeline
					label="Thread"
					workspaceSlug={workspaceSlug}
					workspaceName={workspaceName}
					state={timeline}
					developer={developer}
					livePaused={livePaused}
					jumpTo={jumpTo}
					lead={
						<div className="flex flex-col gap-4">
							<ConversationMessage
								message={parent}
								subject="Thread starter"
								developer={developer}
								workspaceSlug={workspaceSlug}
							/>
							{replies > 0 && (
								<Marker variant="separator">
									<MarkerContent>{replies === 1 ? "1 reply" : `${replies} replies`}</MarkerContent>
								</Marker>
							)}
						</div>
					}
					actions={canAskHere ? actions : { ...actions, ask: undefined }}
					composer={
						canAskHere ? (
							<ConversationComposer
								label="Reply in thread"
								placeholder="Reply in thread"
								focusOnMount={focusComposer}
								controller={replyController}
								draftKey={`${workspaceSlug}:thread:${parentEntryId}`}
								onSend={(text) => {
									actions.send(text, { parentEntryId: parent.id });
								}}
								stop={
									stoppable === undefined
										? undefined
										: {
												label: "Stop answer in this thread",
												onStop: () => actions.onStop(stoppable),
											}
								}
							/>
						) : undefined
					}
				/>
			);
		}
	}
}
