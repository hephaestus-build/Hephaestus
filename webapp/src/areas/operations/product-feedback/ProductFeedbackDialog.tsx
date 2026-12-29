import type { InputController } from "@ui-sdk/core/input";
import { CircleAlertIcon, MessageSquarePlus, Minus, XIcon } from "lucide-react";
import { type ReactNode, type RefObject, useId, useRef, useState } from "react";

import type { FeedbackRequest } from "@/api/types.gen";
import { Alert, AlertAction, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogForm,
	DialogTitle,
} from "@/components/ui/dialog";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Kbd } from "@/components/ui/kbd";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import {
	FEEDBACK_SHORTCUT,
	useFocusedShortcut,
	SEND_SHORTCUT,
	shortcutAria,
	shortcutLabel,
} from "@/lib/keyboard-shortcuts";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

import { SHARING_COPY } from "./sharing-copy";

/** The server's `FeedbackRequest` limits; a longer value is refused, so the sender never sees a cut. */
export const MESSAGE_MAX_LENGTH = 5000;
const EMPTY_MESSAGE = "Write your feedback before sending.";
export const PAGE_PATH_MAX_LENGTH = 500;
/** The counter appears once this many characters are left, not before: a count nobody is near is noise. */
const COUNTER_THRESHOLD = 500;

/**
 * What the composer can offer about a public issue. `off`: the instance does not file to GitHub.
 * `private`: reports become private issues, because there is no public repository. `public`: the
 * person can tick the box; `remembered` is their earlier tick. No state blocks Send: a report whose
 * box was not shown stays private.
 */
export type ProductFeedbackSharingChoice =
	| { status: "loading" }
	| { status: "error" }
	| { status: "off" }
	| { status: "private" }
	| { status: "public"; remembered: boolean };

/**
 * `open`: the panel shows. `minimized`: only a bar in the corner shows. `closed`: nothing shows.
 * The draft survives all three; only an accepted send clears it.
 */
export type ProductFeedbackComposerView = "open" | "minimized" | "closed";

/** True whatever the instance shares: the server saves each report for its admins before anything else. */
const ADMINS_READ = "The admins of this server read it, with your name and email address.";

/** Where else a report goes, from what the instance does with it. */
function destinationCopy(sharing: ProductFeedbackSharingChoice): string {
	if (sharing.status === "off") {
		return "They can later send it to GitHub as a private issue, without your name. An AI model then drafts that issue.";
	}
	if (sharing.status === "private") {
		return "An AI model drafts a private GitHub issue for the Hephaestus maintainers. Your name and email address stay on this instance.";
	}
	if (sharing.status === "public") {
		return "An AI model drafts a GitHub issue for the Hephaestus maintainers. It stays private unless you select the public option below.";
	}
	return "It stays private. An AI model may draft a private GitHub issue for the Hephaestus maintainers.";
}

/** A question gets no answer from a report, so it leads to the people who can give one. */
const SUBJECTS = [
	{ value: "BUG", label: "Bug", placeholder: "What did you do, and what happened?" },
	{ value: "IDEA", label: "Idea", placeholder: "What would you change?" },
	{ value: "QUESTION", label: "Question", placeholder: undefined },
] as const;

export interface ProductFeedbackDialogProps {
	view: ProductFeedbackComposerView;
	onViewChange: (view: ProductFeedbackComposerView) => void;
	/** The page's route, such as `/w/$workspaceSlug/work`, never its address: no workspace slug or id. */
	pagePath?: string;
	sharing: ProductFeedbackSharingChoice;
	pending: boolean;
	error?: string;
	/** Resolves to whether the submission was accepted; the draft is cleared only then. */
	onSubmit: (request: FeedbackRequest) => Promise<boolean>;
	reportsLink: ReactNode;
	/** Where questions get an answer. It takes the place of the form while the person has a question. */
	whoCanHelp: ReactNode;
	/** The control that opens the form; Close returns focus there. */
	returnFocus?: RefObject<HTMLElement | null>;
	/** Lets the opener return to the draft while the panel stays open. */
	messageController?: InputController;
}

/**
 * A non-modal panel docked in the bottom-right corner. The person reports on the page they are
 * looking at, so the page stays visible and usable: no backdrop, no blur, no focus trap, and a press
 * on the page does not dismiss it. A modal dialog was rejected because it hid the very screen the
 * report is about. Kept mounted by the shell so closing or navigating inside the app preserves the
 * draft.
 */
export function ProductFeedbackDialog({
	view,
	onViewChange,
	pagePath,
	sharing,
	pending,
	error,
	onSubmit,
	reportsLink,
	whoCanHelp,
	returnFocus,
	messageController,
}: ProductFeedbackDialogProps) {
	const id = useId();
	const form = useRef<HTMLFormElement>(null);
	useFocusedShortcut(form, view === "open" ? SEND_SHORTCUT.keys[0] : null, () =>
		form.current?.requestSubmit(),
	);
	const draftButton = useRef<HTMLButtonElement>(null);
	const [subject, setSubject] = useState<(typeof SUBJECTS)[number]["value"]>();
	const [message, setMessage] = useState("");
	// A resumed draft still describes its original page, even after navigation to report history.
	const [draftPage, setDraftPage] = useState<string>();
	const [shareChoice, setShareChoice] = useState<boolean>();

	const isQuestion = subject === "QUESTION";
	if (view !== "open" && isQuestion) {
		// The next open starts at the form.
		setSubject(undefined);
	}
	const attachedPage = draftPage ?? pagePath;
	const share = shareChoice ?? (sharing.status === "public" && sharing.remembered);

	const remaining = MESSAGE_MAX_LENGTH - message.length;
	// An empty form has no draft to keep in the corner, so setting it aside closes it.
	const setAside = () => onViewChange(hasText(message) ? "minimized" : "closed");
	const submit = async () => {
		if (pending || isQuestion || !message.trim()) {
			return;
		}
		const accepted = await onSubmit({
			kind: subject ?? "FEEDBACK",
			message: message.trim(),
			pagePath: attachedPage,
			// Explicit for each report: a box the person did not see never publishes by a remembered choice.
			share: sharing.status === "public" && share,
		});
		if (accepted) {
			setSubject(undefined);
			setMessage("");
			setDraftPage(undefined);
			setShareChoice(undefined);
		}
	};
	return (
		<>
			{view === "minimized" && (
				// Above the corner where toasts appear, so a toast never covers the draft.
				<div className="fixed right-4 bottom-20 z-50">
					<Button
						ref={draftButton}
						variant="outline"
						shape="pill"
						size="lg"
						className="shadow-lg"
						onClick={() => onViewChange("open")}
					>
						<MessageSquarePlus data-icon="inline-start" aria-hidden />
						Feedback draft
					</Button>
				</div>
			)}
			{/* Not modal, so UI SDK hears Escape only while focus is in the panel, and a press on the page
			    leaves it open. */}
			<Dialog
				open={view === "open"}
				modal={false}
				onOpenChange={(next, details) => {
					if (next) {
						onViewChange("open");
						return;
					}
					if (details.reason === "escape-key") {
						setAside();
						return;
					}
					onViewChange("closed");
				}}
			>
				<DialogContent
					data-slot="product-feedback-composer"
					initialFocus="textarea"
					finalFocus={() => draftButton.current ?? returnFocus?.current}
					placement="docked"
					showCloseButton={false}
				>
					<DialogForm
						noValidate={false}
						ref={form}
						aria-busy={pending}
						onSubmit={(event) => {
							event.preventDefault();
							void submit();
						}}
					>
						<div className="flex shrink-0 items-center gap-2 border-b py-2 pr-2 pl-4">
							<DialogTitle className="flex min-w-0 flex-1 items-center gap-2 text-base leading-none font-medium">
								Send feedback
								<Kbd aria-hidden className="pointer-coarse:hidden">
									{shortcutLabel(FEEDBACK_SHORTCUT)}
								</Kbd>
							</DialogTitle>
							<Tooltip>
								<TooltipTrigger
									render={
										<Button
											type="button"
											variant="ghost"
											size="icon-sm"
											aria-label="Minimize"
											onClick={setAside}
										/>
									}
								>
									<Minus />
								</TooltipTrigger>
								<TooltipContent>Minimize</TooltipContent>
							</Tooltip>
							<Tooltip>
								<TooltipTrigger
									render={
										<DialogClose
											render={
												<Button type="button" variant="ghost" size="icon-sm" aria-label="Close" />
											}
										/>
									}
								>
									<XIcon />
								</TooltipTrigger>
								<TooltipContent>Close</TooltipContent>
							</Tooltip>
						</div>
						<div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto overscroll-contain p-4">
							<FieldSet disabled={pending}>
								<FieldLegend className="sr-only">What it is about</FieldLegend>
								<RadioGroup
									value={subject ?? null}
									onValueChange={setSubject}
									aria-label="What it is about"
									className="flex flex-wrap gap-x-5"
								>
									{SUBJECTS.map(({ value, label }) => (
										<Field key={value} orientation="horizontal" className="w-auto">
											<RadioGroupItem id={`${id}-${value}`} value={value} />
											<FieldLabel htmlFor={`${id}-${value}`}>{label}</FieldLabel>
										</Field>
									))}
								</RadioGroup>
							</FieldSet>
							{isQuestion ? (
								<DialogDescription render={<div />}>{whoCanHelp}</DialogDescription>
							) : (
								<>
									<div>
										<DialogDescription>{ADMINS_READ}</DialogDescription>
										<Collapsible>
											<CollapsibleSummary>What happens to it</CollapsibleSummary>
											<CollapsibleContent>
												<div className="space-y-2 pb-1 text-sm text-muted-foreground">
													<p>{destinationCopy(sharing)}</p>
													<p>
														{attachedPage === undefined
															? "It includes the app version."
															: "It includes the app version and the page where you started it."}
													</p>
													<p>Leave out passwords and other people’s personal details.</p>
												</div>
											</CollapsibleContent>
										</Collapsible>
									</div>
									<FieldSet disabled={pending} className="gap-6">
										<Field>
											<FieldLabel>Your feedback</FieldLabel>
											<Textarea
												// A required textarea accepts spaces. Treat a blank report like an empty one.
												ref={(field) =>
													field?.setCustomValidity(
														message !== "" && !message.trim() ? EMPTY_MESSAGE : "",
													)
												}
												controller={messageController}
												id={`${id}-message`}
												name="message"
												autoComplete="off"
												required
												value={message}
												maxLength={MESSAGE_MAX_LENGTH}
												className="min-h-32"
												placeholder={
													SUBJECTS.find(({ value }) => value === subject)?.placeholder ??
													"What happened, or what would you change?"
												}
												onChange={(event) => {
													const next = event.target.value;
													setDraftPage((previous) =>
														hasText(next) ? (previous ?? pagePath) : undefined,
													);
													setMessage(next);
												}}
											/>
											<span
												aria-live="polite"
												className="text-xs text-muted-foreground tabular-nums empty:sr-only"
											>
												{remaining <= COUNTER_THRESHOLD &&
													`${formatNumber(remaining)} characters left`}
											</span>
											<FieldError>{EMPTY_MESSAGE}</FieldError>
										</Field>
										{sharing.status === "loading" && <SharingSkeleton />}
										{sharing.status === "public" && (
											<Field orientation="horizontal">
												<Checkbox checked={share} onCheckedChange={setShareChoice} />
												<FieldContent>
													<FieldLabel>{SHARING_COPY.label}</FieldLabel>
													<FieldDescription>{SHARING_COPY.detail}</FieldDescription>
												</FieldContent>
											</Field>
										)}
									</FieldSet>
									<AlertRegion priority="assertive">
										{hasText(error) && (
											<Alert variant="destructive">
												<CircleAlertIcon aria-hidden />
												<AlertDescription>{error}</AlertDescription>
												<AlertAction>{reportsLink}</AlertAction>
											</Alert>
										)}
									</AlertRegion>
								</>
							)}
						</div>
						{!isQuestion && (
							<div className="flex shrink-0 items-center justify-between gap-4 border-t bg-muted/50 px-4 py-3">
								<span>{!hasText(error) && reportsLink}</span>
								<Button
									pending={pending}
									type="submit"
									aria-keyshortcuts={shortcutAria(SEND_SHORTCUT)}
									data-agent-confirm="Sends your report about Hephaestus to the admins of this instance."
								>
									{pending ? "Sending…" : "Send"}
									{!pending && (
										<span aria-hidden className="text-xs pointer-coarse:hidden">
											{shortcutLabel(SEND_SHORTCUT)}
										</span>
									)}
								</Button>
							</div>
						)}
					</DialogForm>
				</DialogContent>
			</Dialog>
		</>
	);
}

function SharingSkeleton() {
	return (
		<>
			<span className="sr-only">Loading the sharing option…</span>
			<Skeleton className="h-16 w-full" />
		</>
	);
}
