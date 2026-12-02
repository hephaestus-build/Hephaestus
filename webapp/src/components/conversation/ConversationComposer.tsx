import { ArrowUpIcon, LockIcon, SquareIcon, UsersIcon } from "lucide-react";
import {
	type ReactNode,
	type SubmitEvent,
	use,
	useId,
	useLayoutEffect,
	useRef,
	useState,
} from "react";

import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupTextarea,
} from "@/components/ui/input-group";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useMediaQuery } from "@/hooks/use-media-query";
import { useDraft, writeDraft } from "@/lib/composer-drafts";
import { isComposing, isShortcut, SEND_SHORTCUT } from "@/lib/keyboard-shortcuts";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { ComposerDescription } from "./composer-description";

/**
 * Who reads what is sent from this composer. It is fixed for the composer: a draft never moves to another audience,
 * because each audience has its own composer and its own draft.
 */
export type ComposerAudience = { kind: "PRIVATE" } | { kind: "TEAM"; teamName: string };

function AudienceLabel({ audience, id }: { audience: ComposerAudience; id: string }) {
	const Icon = audience.kind === "PRIVATE" ? LockIcon : UsersIcon;
	// The icon keeps its size while a long team name shortens.
	return (
		<span
			id={id}
			className="inline-flex max-w-full min-w-0 items-center gap-1 text-xs text-muted-foreground"
		>
			<Icon aria-hidden className="size-3.5 shrink-0" />
			{audience.kind === "PRIVATE" ? (
				"Only you"
			) : (
				<span className="truncate">
					Team <bdi>{audience.teamName}</bdi>
				</span>
			)}
		</span>
	);
}

export interface ConversationComposerProps {
	/** Names the field, so the main composer and a thread's are told apart on one screen. */
	label: string;
	placeholder: string;
	onSend: (text: string) => void;
	/**
	 * Offered while Hephaestus answers in this scope. Sending stays open: a message then waits as a
	 * follow-up. `label` names it apart from another scope's Stop.
	 */
	stop?: { label: string; onStop: () => void };
	/** What travels with the message, such as the page it was asked from. */
	context?: ReactNode;
	/** Takes focus on mount, for a composer in a panel the developer just opened. */
	focusOnMount?: boolean;
	/** Changes to focus a composer that is already mounted, for example after choosing a question. */
	focusRequest?: number;
	/** Keeps unsent text under this key, such as one per thread, so returning to it restores the draft. */
	draftKey?: string;
	/** Who reads what is sent, shown beside the controls for as long as the composer shows. */
	audience?: ComposerAudience;
}

/**
 * A touch screen, as its main pointer tells: a phone keyboard has no Shift, so Enter there has to
 * start a new line. A tablet with a hardware keyboard may report this too, so Cmd or Ctrl with
 * Enter still sends.
 */
const TOUCH = "(pointer: coarse)";

/**
 * Where the developer writes to Hephaestus. Enter sends and Shift+Enter starts a new line. On a touch
 * screen, Enter starts a new line, and Send or Cmd or Ctrl with Enter sends. An empty field
 * is one line tall and grows with what is written. The row below it holds the context and the
 * controls; where they do not fit side by side, as a long page name with Stop in a phone's panel,
 * the controls wrap below the context, and the context's name shortens before it leaves the row.
 */
export function ConversationComposer(props: ConversationComposerProps) {
	const { draftKey, audience } = props;
	const audienceKey =
		audience?.kind === "TEAM" ? `TEAM:${audience.teamName}` : (audience?.kind ?? "");
	// An unkeyed draft is local to this field, and must be cleared if the audience changes.
	return <ComposerForm key={`${draftKey ?? ""}\u0000${audienceKey}`} {...props} />;
}

function ComposerForm({
	label,
	placeholder,
	onSend,
	stop,
	context,
	focusOnMount = false,
	focusRequest,
	draftKey,
	audience,
}: ConversationComposerProps) {
	const audienceId = useId();
	const textareaRef = useRef<HTMLTextAreaElement>(null);
	const previousFocusRequest = useRef(focusRequest);
	useLayoutEffect(() => {
		if (focusRequest !== previousFocusRequest.current) {
			previousFocusRequest.current = focusRequest;
			textareaRef.current?.focus({ preventScroll: true });
		}
	}, [focusRequest]);
	const draft = useDraft(draftKey);
	const [localInput, setLocalInput] = useState("");
	const input = draftKey === undefined ? localInput : draft;
	const setInput = (text: string) => {
		if (draftKey === undefined) {
			setLocalInput(text);
		} else {
			writeDraft(draftKey, text);
		}
	};
	const canSend = hasText(input.trim());
	// The conversation's AI disclosure, read with the field's name when it takes focus.
	const describedBy = use(ComposerDescription);
	const touch = useMediaQuery(TOUCH);

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!canSend) {
			return;
		}
		onSend(input.trim());
		setInput("");
		// Back to the text after a click on Send, but not on a touch screen, where focusing the field
		// raises the keyboard over the answer the developer is about to read.
		if (window.matchMedia("(pointer: fine)").matches) {
			textareaRef.current?.focus();
		}
	};

	return (
		<form onSubmit={handleSubmit}>
			<InputGroup>
				<InputGroupTextarea
					dir="auto"
					ref={textareaRef}
					aria-label={label}
					aria-describedby={
						[audience === undefined ? undefined : audienceId, describedBy]
							.filter((id) => id !== undefined)
							.join(" ") || undefined
					}
					className="max-h-48 min-h-0"
					placeholder={placeholder}
					value={input}
					onChange={(event) => setInput(event.target.value)}
					enterKeyHint={touch ? "enter" : "send"}
					onKeyDown={(event) => {
						// On a touch screen Enter starts a new line, and the send shortcut sends.
						const sends = touch
							? isShortcut(event.nativeEvent, SEND_SHORTCUT)
							: event.key === "Enter" && !event.shiftKey && !isComposing(event.nativeEvent);
						if (sends) {
							event.preventDefault();
							event.currentTarget.form?.requestSubmit();
						}
					}}
					// oxlint-disable-next-line jsx-a11y/no-autofocus -- Only where the composer is the one field of a surface the developer just opened: the Hephaestus panel, or a thread they chose to reply in.
					autoFocus={focusOnMount}
					// A popup the composer opens in moves its focus after mount; UI SDK sends it here.
					data-autofocus={focusOnMount ? "" : undefined}
				/>
				<InputGroupAddon align="block-end" className="flex-wrap">
					{audience !== undefined && <AudienceLabel audience={audience} id={audienceId} />}
					{rendersContent(context) && <div className="flex min-w-0 *:min-w-0">{context}</div>}
					<div className="ml-auto flex items-center gap-1">
						{stop && (
							<Tooltip>
								<TooltipTrigger
									render={
										<InputGroupButton
											variant="outline"
											size="icon-sm"
											aria-label={stop.label}
											onClick={stop.onStop}
										/>
									}
								>
									<SquareIcon fill="currentColor" strokeWidth={0} />
								</TooltipTrigger>
								<TooltipContent>{stop.label}</TooltipContent>
							</Tooltip>
						)}
						<InputGroupButton
							type="submit"
							variant="default"
							size="icon-sm"
							aria-label="Send message"
							disabled={!canSend}
						>
							<ArrowUpIcon />
						</InputGroupButton>
					</div>
				</InputGroupAddon>
			</InputGroup>
		</form>
	);
}
