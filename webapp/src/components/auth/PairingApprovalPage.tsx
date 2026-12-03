import { useId, useState } from "react";

import { HOST_KIND_LABELS, type HostKind } from "@/components/auth/host-kind";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { useNow } from "@/components/common/use-now";
import { PageLayout } from "@/components/layout/PageLayout";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { formatDayTime, formatTime } from "@/lib/dates";

/** One team project the member may connect the editor to. */
export interface PairingTeam {
	workspaceSlug: string;
	workspaceName: string;
	teamId: string;
	teamName: string;
}

/** The pairing request that the typed code found. */
export interface PairingRequestView {
	hostKind: HostKind;
	createdAt: Date;
	expiresAt: Date;
	/** The member's current team projects, in every workspace. */
	teams: PairingTeam[];
}

/** Why the server did not find a request for the code. `FAILED` is any answer the page cannot name. */
export type PairingCodeRefusal = "CODE_UNKNOWN" | "ATTEMPT_LIMIT" | "RATE_LIMITED" | "FAILED";

/** Why the server did not approve or refuse the request. */
export type PairingAnswerRefusal = "ACCOUNT_NOT_ACTIVE" | "PAIRING_UNAVAILABLE" | "FAILED";

export type PairingApprovalState =
	| {
			step: "code";
			looking: boolean;
			refusal?: { reason: PairingCodeRefusal; retryAt?: Date };
			onLookup: (code: string) => void;
	  }
	| {
			step: "request";
			request: PairingRequestView;
			pending?: "approve" | "refuse";
			refusal?: PairingAnswerRefusal;
			onApprove: (team: PairingTeam) => void;
			onRefuse: () => void;
			/** Back to the code field, to type another code. */
			onRestart: () => void;
	  }
	| { step: "approved"; hostKind: HostKind; teamName: string }
	| { step: "refused"; hostKind: HostKind };

export interface PairingApprovalPageProps {
	state: PairingApprovalState;
}

/** The plugin shows the code as `BCDF-GHJK`: 8 consonants without look-alikes (RFC 8628 § 6.1). */
const CODE_PATTERN = /^[BCDFGHJKLMNPQRSTVWXZ]{8}$/u;

/** The server reads the code the same way, so what the member types may keep its case, spaces and dash. */
function normalizeCode(typed: string): string {
	return typed.toUpperCase().replaceAll(/[\s-]/gu, "");
}

/**
 * Where a member lets an editor, such as the Figma plugin, act for one of their team projects (ADR 0166).
 * The member types the code that the editor shows: the page never takes it from the address, so a code
 * that someone else sent cannot be approved by one click.
 */
export function PairingApprovalPage({ state }: PairingApprovalPageProps) {
	const id = useId();
	return (
		<PageLayout className="max-w-xl py-10">
			<HephaestusLogo className="h-8 w-auto" />
			<section aria-labelledby={`${id}-heading`} className="space-y-4">
				<h1 id={`${id}-heading`} className="text-2xl font-semibold">
					Connect an editor
				</h1>
				<Step state={state} />
			</section>
		</PageLayout>
	);
}

/** A step that replaces the one before it takes the focus, so a screen reader hears where it is. */
function focusOnMount(node: HTMLElement | null) {
	node?.focus();
}

function Step({ state }: PairingApprovalPageProps) {
	switch (state.step) {
		case "code": {
			return <CodeStep {...state} />;
		}
		case "request": {
			return <RequestStep {...state} />;
		}
		case "approved": {
			return (
				<Alert role="none">
					<AlertTitle ref={focusOnMount} tabIndex={-1}>
						Connected to {state.teamName}
					</AlertTitle>
					<AlertDescription>
						Go back to the {HOST_KIND_LABELS[state.hostKind]}. For the next 60 minutes, it can
						submit work to {state.teamName} and show the team’s reviews. To end it sooner, revoke it
						in Settings, under Connected editors.
					</AlertDescription>
				</Alert>
			);
		}
		case "refused": {
			return (
				<Alert role="none">
					<AlertTitle ref={focusOnMount} tabIndex={-1}>
						Request refused
					</AlertTitle>
					<AlertDescription>
						The {HOST_KIND_LABELS[state.hostKind]} cannot use this request. If you did not start it,
						you need to do nothing more.
					</AlertDescription>
				</Alert>
			);
		}
	}
}

function codeRefusalText(
	refusal: NonNullable<Extract<PairingApprovalState, { step: "code" }>["refusal"]>,
) {
	const later =
		refusal.retryAt === undefined
			? "Try again later."
			: `Try again after ${formatTime(refusal.retryAt)}.`;
	switch (refusal.reason) {
		case "CODE_UNKNOWN": {
			return "No open request has this code. Check the code in the editor, or start again there: a code works for 5 minutes.";
		}
		case "ATTEMPT_LIMIT": {
			return `Too many wrong codes. ${later}`;
		}
		case "RATE_LIMITED": {
			return `Too many requests. ${later}`;
		}
		case "FAILED": {
			return "We could not check this code. Try again.";
		}
	}
}

function CodeStep({ looking, refusal, onLookup }: Extract<PairingApprovalState, { step: "code" }>) {
	const id = useId();
	const [typed, setTyped] = useState("");
	const [notACode, setNotACode] = useState(false);
	let error: string | undefined;
	if (notACode) {
		error = "This is not a code from an editor. A code has 8 letters, such as BCDF-GHJK.";
	} else if (refusal !== undefined) {
		error = codeRefusalText(refusal);
	}
	return (
		<form
			className="space-y-4"
			onSubmit={(event) => {
				event.preventDefault();
				const code = normalizeCode(typed);
				// A typing error is caught here, so it does not count as a wrong code against the account.
				if (!CODE_PATTERN.test(code)) {
					setNotACode(true);
					return;
				}
				onLookup(code);
			}}
		>
			<p>Type the code that the editor shows. Approve only a request that you started yourself.</p>
			<Field data-invalid={error !== undefined}>
				<FieldLabel htmlFor={`${id}-code`}>Code</FieldLabel>
				<Input
					id={`${id}-code`}
					value={typed}
					onValueChange={(value) => {
						setTyped(value);
						setNotACode(false);
					}}
					autoComplete="off"
					autoCapitalize="characters"
					spellCheck={false}
					maxLength={16}
					className="max-w-48"
					aria-invalid={error !== undefined}
					aria-describedby={`${id}-help`}
				/>
				<FieldDescription id={`${id}-help`}>
					Hephaestus never asks for this code by email or chat.
				</FieldDescription>
				<FieldError>{error}</FieldError>
			</Field>
			<Button type="submit" pending={looking} disabled={looking || typed.trim() === ""}>
				Continue
			</Button>
		</form>
	);
}

const ANSWER_REFUSALS: Record<PairingAnswerRefusal, { title: string; text: string }> = {
	ACCOUNT_NOT_ACTIVE: {
		title: "Your account cannot connect an editor",
		text: "Your account is not active. Ask your instance admin.",
	},
	PAIRING_UNAVAILABLE: {
		title: "This request is no longer open",
		text: "It was answered or ended, or you are no longer a member of that team project. Start again in the editor.",
	},
	FAILED: { title: "We could not send your answer", text: "Try again." },
};

function RequestStep({
	request,
	pending,
	refusal,
	onApprove,
	onRefuse,
	onRestart,
}: Extract<PairingApprovalState, { step: "request" }>) {
	const id = useId();
	const now = useNow();
	const [teamId, setTeamId] = useState<string | null>(
		request.teams.length === 1 ? (request.teams[0]?.teamId ?? null) : null,
	);
	const team = request.teams.find((candidate) => candidate.teamId === teamId);
	const expired = now >= request.expiresAt.getTime();
	const busy = pending !== undefined;
	const host = HOST_KIND_LABELS[request.hostKind];
	const expiredNotice = expired && (
		<Alert>
			<AlertTitle>This request has ended</AlertTitle>
			<AlertDescription>A request works for 5 minutes. Start again in the editor.</AlertDescription>
		</Alert>
	);
	const noTeamNotice = !expired && request.teams.length === 0 && (
		<Alert>
			<AlertTitle>You are not in a team project</AlertTitle>
			<AlertDescription>
				Only a current member of a team project can connect an editor. Ask your course staff for the
				team project’s join link.
			</AlertDescription>
		</Alert>
	);
	return (
		<div className="space-y-4">
			<div>
				<h2 ref={focusOnMount} tabIndex={-1} className="text-lg font-medium">
					The {host} asks to connect
				</h2>
				<p className="text-sm text-muted-foreground">
					Asked {formatDayTime(request.createdAt, new Date(now))}. The request ends at{" "}
					{formatTime(request.expiresAt)}.
				</p>
			</div>
			<AlertRegion>{expiredNotice}</AlertRegion>
			{noTeamNotice}
			{!expired && request.teams.length > 0 && (
				<>
					<p id={`${id}-teams`} className="text-sm font-medium">
						Team project
					</p>
					<RadioGroup
						value={teamId}
						onValueChange={setTeamId}
						disabled={busy}
						aria-labelledby={`${id}-teams`}
						className="gap-3"
					>
						{request.teams.map((candidate) => (
							<FieldLabel key={candidate.teamId} htmlFor={`${id}-${candidate.teamId}`}>
								<Field orientation="horizontal">
									<FieldContent>
										<FieldTitle id={`${id}-${candidate.teamId}-name`}>
											{candidate.teamName}
										</FieldTitle>
										<FieldDescription id={`${id}-${candidate.teamId}-workspace`}>
											{candidate.workspaceName}
										</FieldDescription>
									</FieldContent>
									<RadioGroupItem
										id={`${id}-${candidate.teamId}`}
										value={candidate.teamId}
										aria-labelledby={`${id}-${candidate.teamId}-name`}
										aria-describedby={`${id}-${candidate.teamId}-workspace`}
									/>
								</Field>
							</FieldLabel>
						))}
					</RadioGroup>
					<p className="text-sm text-muted-foreground">
						For 60 minutes, the editor can submit work to this team project and show the team’s
						reviews. It can do nothing else in Hephaestus. The team’s current members and the
						workspace’s staff see what it submits.
					</p>
				</>
			)}
			{/* The one announcer of an answer's outcome: it exists before a message lands in it. */}
			<div aria-live="polite" aria-atomic="true">
				{refusal !== undefined && (
					<Alert role="none" variant="destructive">
						<AlertTitle>{ANSWER_REFUSALS[refusal].title}</AlertTitle>
						<AlertDescription>{ANSWER_REFUSALS[refusal].text}</AlertDescription>
					</Alert>
				)}
			</div>
			<div className="flex flex-wrap gap-2">
				{expired || refusal === "PAIRING_UNAVAILABLE" ? (
					<Button onClick={onRestart}>Type another code</Button>
				) : (
					<>
						{request.teams.length > 0 && (
							<Button
								onClick={() => {
									if (team !== undefined) {
										onApprove(team);
									}
								}}
								pending={pending === "approve"}
								disabled={busy || team === undefined}
							>
								Approve
							</Button>
						)}
						<Button
							variant="outline"
							onClick={onRefuse}
							pending={pending === "refuse"}
							disabled={busy}
						>
							Refuse
						</Button>
					</>
				)}
			</div>
		</div>
	);
}
