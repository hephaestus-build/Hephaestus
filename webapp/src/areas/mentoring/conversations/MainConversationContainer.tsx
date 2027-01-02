import { Link } from "@tanstack/react-router";
import { useState } from "react";

import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { useHasDraft, writeDraft } from "@/lib/drafts";

import { mainConversationDraftKey } from "./composer-drafts";
import { ConversationComposer } from "./ConversationComposer";
import { ConversationTimeline } from "./ConversationTimeline";
import { Greeting } from "./Greeting";
import { type AskedSubject, chooseSubject } from "./question-subject";
import { liveTurnOf } from "./timeline-rows";
import type { ThreadActions } from "./timeline-state";
import {
	useConversationActions,
	useConversationTimeline,
	useMarkConversationRead,
} from "./use-conversation";
import { useDeveloper } from "./use-developer";

export interface MainConversationContainerProps {
	workspaceSlug: string;
	/** Another conversation than the main one. */
	room?: string;
	/** The name of the workspace, for the AI disclosure. Left out where the reader's list does not hold it. */
	workspaceName?: string;
	/** Whether the reader can ask here. Without it, there is no composer and no way to ask again. */
	canAsk: boolean;
	/** Whether the workspace reviews practices, so the welcome claims a review only where one can come. */
	practiceReviews: boolean;
	livePaused: boolean;
	threadActions: (parentEntryId: string) => ThreadActions;
	/** What the next question is about. It is sent with the question while the developer keeps it. */
	subject?: AskedSubject;
	jumpTo?: string;
	/** The Hephaestus panel was just opened, so its composer takes focus. */
	focusComposer?: boolean;
	/** The palette asked to focus the main composer. */
	focusRequest?: number;
}

export function MainConversationContainer({
	workspaceSlug,
	room,
	workspaceName,
	canAsk,
	practiceReviews,
	livePaused,
	threadActions,
	subject,
	jumpTo,
	focusComposer = false,
	focusRequest = 0,
}: MainConversationContainerProps) {
	const developer = useDeveloper();
	const state = useConversationTimeline(workspaceSlug, room);
	const actions = useConversationActions(workspaceSlug, room);
	// Reading the conversation here, on the conversation page or in the Hephaestus panel, clears the
	// sidebar's unread dot, for answers in its threads too.
	useMarkConversationRead(workspaceSlug, room);
	const stoppable = state.status === "ready" ? liveTurnOf(state.turns)?.id : undefined;
	const draftKey =
		room === undefined
			? mainConversationDraftKey(workspaceSlug)
			: JSON.stringify([workspaceSlug, room]);
	const drafting = useHasDraft(draftKey);
	const [exampleFocusRequest, setExampleFocusRequest] = useState(0);
	const askExample = (question: string) => {
		writeDraft(draftKey, question);
		setExampleFocusRequest((request) => request + 1);
	};
	return (
		<ConversationTimeline
			label="Your conversation"
			workspaceSlug={workspaceSlug}
			workspaceName={workspaceName}
			state={state}
			developer={developer}
			threadActions={threadActions}
			livePaused={livePaused}
			jumpTo={jumpTo}
			actions={canAsk ? actions : { ...actions, ask: undefined }}
			empty={
				// Where the developer cannot ask, the notice above the conversation says why and what to do.
				canAsk ? (
					<Greeting
						onAsk={drafting ? undefined : askExample}
						practiceReviews={practiceReviews}
						goalsLink={<Link to="/our-work" search={{ chromeWorkspace: workspaceSlug }} />}
					/>
				) : undefined
			}
			composer={
				canAsk ? (
					<ConversationComposer
						label="Message Hephaestus"
						placeholder="Message Hephaestus"
						focusOnMount={focusComposer || exampleFocusRequest > 0}
						focusRequest={focusRequest + exampleFocusRequest}
						draftKey={draftKey}
						context={
							subject && (
								<RemovableToken
									label={`About ${subject.label}`}
									removeLabel="Do not ask about this work"
									onRemove={subject.onRemove}
								/>
							)
						}
						onSend={(text) => {
							actions.send(text, { about: subject?.about });
							// A chosen part goes with one question. Open work stays offered.
							chooseSubject(workspaceSlug, undefined);
						}}
						stop={
							stoppable === undefined
								? undefined
								: { label: "Stop answer", onStop: () => actions.onStop(stoppable) }
						}
					/>
				) : undefined
			}
		/>
	);
}
