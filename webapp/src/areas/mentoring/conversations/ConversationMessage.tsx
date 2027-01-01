import { Link } from "@tanstack/react-router";
import { use, useId, type ReactNode } from "react";
import { WorkLink, WorkWorkspace } from "@/components/patterns/details/WorkLink";

import type {
	ConversationEntry,
	ConversationLink,
	ConversationShownSubject,
} from "@/api/types.gen";
import { isModelAnswer } from "@/areas/mentoring/lib/is-model-answer";
import { partHash, partName } from "@/areas/mentoring/lib/question-subject";
import {
	MessageAttribution,
	MessageText,
	messageLabel,
	type Speaker,
} from "@/components/patterns/conversation/MessageAttribution";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { InlineLink } from "@/components/ui/inline-link";
import { Message, MessageContent, MessageFooter } from "@/components/ui/message";
import { EvidenceReaderContext } from "@/integrations/citations/readers";
import { ResultExcerpt } from "@/integrations/citations/ResultExcerpt";
import { conversationSource } from "@/integrations/items/conversation";
import { ItemReference } from "@/integrations/items/ItemReference";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { typeOfReference } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { OPENS_PRACTICE_PROFILE } from "@/lib/agent-confirm";
import { AnswerUse } from "./AnswerUse";

/** The developer the conversation belongs to, as their messages are signed. */
export interface MessageAuthor {
	name: string;
	avatarUrl?: string;
}

/** What a message shows. An unsent message has no id or `seq` yet, so it is not a whole entry. */
type ShownMessage = Pick<
	ConversationEntry,
	"kind" | "surface" | "text" | "createdAt" | "editedAt" | "deleted" | "links" | "turnId"
> &
	Partial<Pick<ConversationEntry, "about" | "used">>;

function speakerOf(kind: ShownMessage["kind"], developer: MessageAuthor, ai: boolean): Speaker {
	switch (kind) {
		case "USER": {
			return { ...developer, kind: "member" };
		}
		case "ANSWER": {
			return { kind: "hephaestus", ai };
		}
		default: {
			return { kind: "unknown" };
		}
	}
}

/** Who wrote a message and when, such as "Hephaestus, 10:42". */
export function messageSubject(
	message: Pick<ShownMessage, "kind" | "createdAt">,
	developer: MessageAuthor = YOU,
): string {
	return messageLabel(speakerOf(message.kind, developer, false), message.createdAt);
}

export function visibleLinkText(link: ConversationLink) {
	return link.available && hasText(link.text?.trim()) ? link.text : undefined;
}

const sourceLabels = new Map([
	["CHECK", "Check"],
	["PROBLEM", "Problem"],
	["FEEDBACK", "Feedback"],
]);

function LinkBody({ link, workspaceSlug }: { link: ConversationLink; workspaceSlug?: string }) {
	const labelId = useId();
	const scope = use(EvidenceReaderContext);
	if (!link.available) {
		return <p className="text-sm text-muted-foreground">This source is no longer available.</p>;
	}
	const text = visibleLinkText(link);
	if (text === undefined) {
		return null;
	}
	const label = sourceLabels.get(link.kind);
	const workspace =
		label !== undefined &&
		hasText(workspaceSlug?.trim()) &&
		(!scope || scope.workspaceSlug === workspaceSlug)
			? workspaceSlug
			: undefined;
	const itemId =
		link.itemId !== undefined && Number.isSafeInteger(link.itemId) && link.itemId > 0
			? String(link.itemId)
			: undefined;
	const practice = link.practiceSlug?.trim();
	const check = link.kind === "CHECK";
	const problemOnWork = link.kind === "PROBLEM" && itemId !== undefined;
	const showChecks = check || problemOnWork;
	const practiceLabel = problemOnWork ? "Checks on this work" : "Practice guide";
	return (
		<div
			role="group"
			aria-labelledby={labelId}
			className="my-1 grid min-w-0 grid-cols-1 gap-1.5 border-s-2 ps-3"
		>
			<span id={labelId} className="text-xs font-medium text-muted-foreground">
				{label ?? "Source"}
			</span>
			<MessageText>{text}</MessageText>
			{workspace !== undefined && check && scope && (
				<ResultExcerpt checkId={link.id} piece="HEADER" />
			)}
			{workspace !== undefined && (hasText(itemId) || hasText(practice)) && (
				<div className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
					{hasText(itemId) && (
						<InlineLink
							tone="prose"
							render={<WorkLink workspaceSlug={workspace} itemId={itemId} hash="feedback" />}
						>
							Your feedback on this work
						</InlineLink>
					)}
					{hasText(practice) && (
						<InlineLink
							tone="prose"
							render={
								<Link
									to="/w/$workspaceSlug/practices"
									params={{ workspaceSlug: workspace }}
									preload={false}
									data-agent-confirm={OPENS_PRACTICE_PROFILE}
									search={{
										view: "yours",
										detail: [detailStackKey(practiceLevel(practice))],
										practiceTab: showChecks ? "checks" : "guide",
										check: check ? link.id : undefined,
										checkWork: showChecks ? itemId : undefined,
									}}
								/>
							}
						>
							{check ? "Open check" : practiceLabel}
						</InlineLink>
					)}
				</div>
			)}
		</div>
	);
}

/** The work that a question is about, as the reader may open it now. */
function AskedAbout({
	about: { itemId, part, reference },
	workspaceSlug,
}: {
	about: ConversationShownSubject;
	workspaceSlug?: string;
}) {
	const work = isAvailableReference(reference) ? reference : undefined;
	const name = work && hasText(part) ? partName(part) : undefined;
	return (
		<div className="flex min-w-0 flex-wrap items-baseline gap-x-1.5 text-sm">
			<span className="text-muted-foreground">About</span>
			<WorkWorkspace value={workspaceSlug}>
				<ItemReference to={reference} level="named" itemId={itemId} />
				{hasText(name) && hasText(part) && (
					<InlineLink
						tone="prose"
						className="wrap-anywhere"
						render={
							<WorkLink
								itemId={itemId}
								itemType={work && typeOfReference(work)}
								hash={partHash(part)}
							/>
						}
					>
						{name}
					</InlineLink>
				)}
			</WorkWorkspace>
		</div>
	);
}

const YOU: MessageAuthor = { name: "You" };

export interface ConversationMessageProps {
	message: ShownMessage;
	/** The same subject as the message actions. */
	subject?: string;
	/** Signs the developer's own messages; Hephaestus's need none. */
	developer?: MessageAuthor;
	/** Groups a follow-up from the developer. Answers keep their identity and disclosure. */
	grouped?: boolean;
	/** The answer is still arriving. */
	streaming?: boolean;
	/** Shown under the words, such as a thread summary or where the turn stands. */
	children?: ReactNode;
	/** The message's actions, such as Copy, which a read-only conversation shows too. */
	actions?: ReactNode;
	/** The workspace the feedback Hephaestus showed links into; without it the work is not linked. */
	workspaceSlug?: string;
}

/** An entry of a private conversation with its feedback links, source disclosure and actions. */
export function ConversationMessage({
	message,
	developer = YOU,
	subject = messageSubject(message, developer),
	grouped = false,
	streaming = false,
	children,
	actions,
	workspaceSlug,
}: ConversationMessageProps) {
	const origin = conversationSource(message.surface);
	return (
		<Message>
			<MessageAttribution
				createdAt={message.createdAt}
				speaker={speakerOf(message.kind, developer, isModelAnswer(message))}
				grouped={grouped}
			>
				{origin && <SourceLabel source={origin.source} />}
				{message.editedAt && <span className="font-normal">(edited)</span>}
			</MessageAttribution>
			<MessageContent>
				{!message.deleted && message.about && (
					<AskedAbout about={message.about} workspaceSlug={workspaceSlug} />
				)}
				{message.deleted ? (
					<p className="text-sm text-muted-foreground italic">This message was deleted.</p>
				) : (
					<MessageText streaming={streaming}>{message.text}</MessageText>
				)}
				{!message.deleted &&
					message.links.map((link) => (
						<LinkBody key={`${link.kind}:${link.id}`} link={link} workspaceSlug={workspaceSlug} />
					))}
				{!message.deleted && !streaming && message.used !== undefined && (
					<AnswerUse used={message.used} subject={subject} />
				)}
				{children}
				{rendersContent(actions) && (
					<MessageFooter>
						<div className="opacity-0 group-hover/message:opacity-100 focus-within:opacity-100 motion-safe:transition-opacity no-hover:opacity-100">
							{actions}
						</div>
					</MessageFooter>
				)}
			</MessageContent>
		</Message>
	);
}
