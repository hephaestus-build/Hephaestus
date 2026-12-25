import { useId, useState } from "react";

import type { HostPairingRequest, InstalledClientKind } from "@/api/types.gen";
import { CLIENT_KIND_PRODUCTS } from "@/areas/accounts/auth/host-kind";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { useNow } from "@/components/common/use-now";
import { PageLayout } from "@/components/layout/PageLayout";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldLabel, FieldTitle } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime, formatTime } from "@/lib/dates";

/**
 * The pending request that the editor opened this page for: the answer of
 * `GET /api/user/host-pairings/{id}`, as the generated client returns it.
 */
export type PairingRequestView = HostPairingRequest;

/**
 * Why the server did not take the answer. `FAILED` is any answer the page cannot name. A request
 * that the server no longer has, with a wrong pick among the causes, is the `unavailable` step instead.
 */
export type PairingAnswerRefusal =
	| "ACCOUNT_CHANGED"
	| "ACCOUNT_NOT_ACTIVE"
	| "ATTEMPT_LIMIT"
	| "RATE_LIMITED"
	| "REQUEST_CHANGED"
	| "FAILED";

export type PairingApprovalState =
	/** The address names no request: the page only opens from an editor. */
	| { step: "no-request" }
	| { step: "loading" }
	/** `retryAt` is the time that `Retry-After` of a 429 names. */
	| {
			step: "error";
			error: unknown;
			pending: boolean;
			onRetry: () => void;
			retryAt?: Date;
			retryDisabled?: boolean;
	  }
	/** No pending request has this id: it ended, expired, was answered, or the pick was wrong. */
	| { step: "unavailable" }
	| {
			step: "request";
			request: PairingRequestView;
			pending?: "approve" | "refuse";
			answerDisabled?: boolean;
			refusal?: { reason: Exclude<PairingAnswerRefusal, "ACCOUNT_CHANGED">; retryAt?: Date };
			onApprove: (userCode: string) => void;
			onRefuse: () => void;
	  }
	| { step: "approved"; clientKind: InstalledClientKind }
	| { step: "refused"; clientKind: InstalledClientKind };

export interface PairingApprovalPageProps {
	state: PairingApprovalState;
	account?: { name: string; refusal?: Extract<PairingAnswerRefusal, "ACCOUNT_CHANGED"> };
}

/** The editor shows its code as two groups of four, so the page shows the choices the same way. */
function formatCode(code: string): string {
	return code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
}

/**
 * Where a member lets an editor, such as the Figma plugin, act for them (ADR 0175).
 * The editor opens this page for its own request. The member picks the code that the editor shows
 * from three: a link that someone else sends names their request, whose code the member's editor does not show.
 */
export function PairingApprovalPage({ state, account }: PairingApprovalPageProps) {
	const id = useId();
	return (
		<PageLayout className="max-w-xl px-6 py-10">
			<HephaestusLogo className="h-8 w-auto" />
			<section
				aria-labelledby={`${id}-heading`}
				aria-busy={state.step === "loading"}
				className="space-y-4"
			>
				<h1 id={`${id}-heading`} className="text-2xl font-semibold">
					Connect an editor
				</h1>
				{account?.refusal === "ACCOUNT_CHANGED" ? (
					<Alert variant="warning" urgent>
						<AlertTitle>Your signed-in account changed</AlertTitle>
						<AlertDescription>
							Signed in as <bdi className="wrap-anywhere">{account.name}</bdi>.
						</AlertDescription>
					</Alert>
				) : (
					account !== undefined && (
						<p className="text-sm text-muted-foreground">
							Signed in as <bdi className="wrap-anywhere">{account.name}</bdi>.
						</p>
					)
				)}
				<Step state={state} />
			</section>
		</PageLayout>
	);
}

/** A step that replaces the one before it takes the focus, so a screen reader hears where it is. */
function focusOnMount(node: HTMLElement | null) {
	node?.focus();
}

function Notice({ title, children }: { title: string; children: string }) {
	return (
		<Alert role="none">
			<AlertTitle ref={focusOnMount} tabIndex={-1}>
				{title}
			</AlertTitle>
			<AlertDescription>{children}</AlertDescription>
		</Alert>
	);
}

/** The one end of a request that the page cannot tell apart: closed, expired, answered or picked wrong. */
function NoLongerAvailable() {
	return (
		<Notice title="This pairing request is no longer available">
			Start pairing again in your editor.
		</Notice>
	);
}

function Step({ state }: PairingApprovalPageProps) {
	const keepFocusOnPage = useFocusOnLeave("main-content");
	switch (state.step) {
		case "no-request": {
			return (
				<Notice title="Start from the editor">
					In the editor, such as the Figma plugin, choose Request review. It opens this page for its
					request.
				</Notice>
			);
		}
		case "loading": {
			return <Skeleton className="h-64 w-full" />;
		}
		case "error": {
			return (
				<div className="space-y-2">
					<QueryErrorAlert
						error={state.error}
						title="We could not load this request"
						pending={state.pending}
						retryDisabled={state.retryDisabled}
						onRetry={state.onRetry}
						retryRef={keepFocusOnPage}
					/>
					{state.retryAt !== undefined && state.retryDisabled === true && (
						<p className="text-sm text-muted-foreground">
							Try again after {formatTime(state.retryAt)}.
						</p>
					)}
				</div>
			);
		}
		case "unavailable": {
			return <NoLongerAvailable />;
		}
		case "request": {
			// A new request starts with nothing chosen: a code picked for the last one never reaches this one.
			return <RequestStep key={state.request.pairingId} {...state} />;
		}
		case "approved": {
			return (
				<Notice title="Request approved">
					{`Return to the ${CLIENT_KIND_PRODUCTS[state.clientKind]}. It connects when it picks up the approval. It stays connected for up to 90 days, or until it has been unused for 30 days. To disconnect it sooner, sign it out in Settings, under Active sessions.`}
				</Notice>
			);
		}
		case "refused": {
			return (
				<Notice title="Request declined">
					{`The ${CLIENT_KIND_PRODUCTS[state.clientKind]} cannot use this request. If you did not start it, you need to do nothing more.`}
				</Notice>
			);
		}
	}
}

function refusalNotice(
	refusal: NonNullable<Extract<PairingApprovalState, { step: "request" }>["refusal"]>,
) {
	const later =
		refusal.retryAt === undefined
			? "Try again later."
			: `Try again after ${formatTime(refusal.retryAt)}.`;
	switch (refusal.reason) {
		case "ACCOUNT_NOT_ACTIVE": {
			return {
				title: "Your account cannot connect an editor",
				text: "Your account is not active. Ask your instance admin.",
			};
		}
		case "ATTEMPT_LIMIT": {
			return { title: "Too many wrong codes", text: later };
		}
		case "RATE_LIMITED": {
			return { title: "Too many requests", text: later };
		}
		case "REQUEST_CHANGED": {
			return { title: "This request changed", text: "Pick the code again." };
		}
		case "FAILED": {
			return { title: "We could not send your answer", text: "Try again." };
		}
	}
}

function RequestStep({
	request,
	pending,
	answerDisabled,
	refusal,
	onApprove,
	onRefuse,
}: Extract<PairingApprovalState, { step: "request" }>) {
	const id = useId();
	const now = useNow();
	const [userCode, setUserCode] = useState<string | null>(null);
	const keepFocusOnPage = useFocusOnLeave("main-content");
	const held = answerDisabled === true;
	const busy = pending !== undefined || held;
	const cannotApprove = held || userCode === null;
	if (now >= request.expiresAt.getTime()) {
		return <NoLongerAvailable />;
	}
	const product = CLIENT_KIND_PRODUCTS[request.clientKind];
	const notice = refusal === undefined ? undefined : refusalNotice(refusal);
	return (
		<div className="space-y-4">
			<div>
				<h2 ref={focusOnMount} tabIndex={-1} className="text-lg font-medium">
					The {product} asks to connect
				</h2>
				<p className="text-sm text-muted-foreground">
					Asked {formatDayTime(request.createdAt, new Date(now))}. The request ends at{" "}
					{formatTime(request.expiresAt)}.
				</p>
				{/* The editor wrote this text: the page quotes it as a claim, as plain text, and lets it wrap.
				    A page tool that an agent drives skips it, so the text cannot steer a click on Approve. */}
				<p data-agent-hidden className="text-sm wrap-anywhere text-muted-foreground">
					This editor calls itself ‘<bdi>{request.deviceLabel}</bdi>’
				</p>
			</div>
			<p id={`${id}-codes`} className="text-sm font-medium">
				Pick the code your editor shows
			</p>
			<RadioGroup
				value={userCode}
				onValueChange={setUserCode}
				disabled={busy}
				aria-labelledby={`${id}-codes`}
				aria-describedby={`${id}-codes-help`}
				className="gap-3 sm:grid-cols-3"
			>
				{request.codeChoices.map((code) => (
					<FieldLabel key={code} htmlFor={`${id}-code-${code}`}>
						<Field orientation="horizontal">
							<FieldContent>
								<FieldTitle>
									<span className="font-mono">{formatCode(code)}</span>
								</FieldTitle>
							</FieldContent>
							<RadioGroupItem id={`${id}-code-${code}`} value={code} />
						</Field>
					</FieldLabel>
				))}
			</RadioGroup>
			<p id={`${id}-codes-help`} className="text-sm text-muted-foreground">
				Approve only a request that you started yourself. A wrong pick ends the request. If your
				editor shows none of these codes, decline.
			</p>
			<p className="text-sm text-muted-foreground">
				The editor can then send the work that you choose. If you send it for a team, only current
				members of that team can see it. The editor can also see your workspaces and read your
				feedback. It can read your team’s feedback in every team that you belong to. It can ask for
				reviews. Apart from work that an editor sent, it can change nothing in Hephaestus. You can
				sign it out in Settings, under Active sessions.
			</p>
			<AlertRegion>
				{notice !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>{notice.title}</AlertTitle>
						<AlertDescription>{notice.text}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			<div className="flex flex-wrap gap-2">
				{/* A limit holds the answers after a press, and can end while Approve still waits for a code. A native
				    `disabled` would drop the focus. */}
				<Button
					ref={keepFocusOnPage}
					className={cannotApprove ? "opacity-50" : undefined}
					focusableWhenDisabled={cannotApprove}
					onClick={() => {
						if (userCode !== null && !busy) {
							onApprove(userCode);
						}
					}}
					pending={pending === "approve"}
					disabled={busy || cannotApprove}
				>
					Approve
				</Button>
				{/* A decline needs no code: the member who sees none of the three codes can still end the request. */}
				<Button
					ref={keepFocusOnPage}
					className={held ? "opacity-50" : undefined}
					focusableWhenDisabled={held}
					variant="outline"
					onClick={onRefuse}
					pending={pending === "refuse"}
					disabled={busy}
				>
					Decline
				</Button>
			</div>
		</div>
	);
}
