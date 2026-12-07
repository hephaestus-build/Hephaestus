import { useId, useState } from "react";

import { HOST_KIND_LABELS, type HostKind } from "@/components/auth/host-kind";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useNow } from "@/components/common/use-now";
import { PageLayout } from "@/components/layout/PageLayout";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime, formatTime } from "@/lib/dates";

/** One team project the member may connect the editor to. */
export interface PairingTeam {
	workspaceSlug: string;
	workspaceName: string;
	teamId: string;
	teamName: string;
}

/** The pending request that the editor opened this page for. */
export interface PairingRequestView {
	pairingId: string;
	hostKind: HostKind;
	createdAt: Date;
	expiresAt: Date;
	/** Three codes in display order: the one that the editor shows and two others. */
	codeChoices: string[];
	/** The member's current team projects, in every workspace. */
	teams: PairingTeam[];
}

/** Why the server did not take the answer. `FAILED` is any answer the page cannot name. */
export type PairingAnswerRefusal =
	| "ACCOUNT_NOT_ACTIVE"
	| "PAIRING_UNAVAILABLE"
	| "ATTEMPT_LIMIT"
	| "RATE_LIMITED"
	| "FAILED";

export type PairingApprovalState =
	/** The address names no request: the page only opens from an editor. */
	| { step: "no-request" }
	| { step: "loading" }
	| { step: "error"; error: unknown; onRetry: () => void }
	/** No pending request has this id: it ended, expired or was answered. */
	| { step: "unavailable" }
	| {
			step: "request";
			request: PairingRequestView;
			pending?: "approve" | "refuse";
			refusal?: { reason: PairingAnswerRefusal; retryAt?: Date };
			onApprove: (answer: { team: PairingTeam; userCode: string }) => void;
			onRefuse: () => void;
	  }
	| { step: "approved"; hostKind: HostKind; teamName: string }
	| { step: "refused"; hostKind: HostKind };

export interface PairingApprovalPageProps {
	state: PairingApprovalState;
}

/** The editor shows its code as two groups of four, so the page shows the choices the same way. */
function formatCode(code: string): string {
	return code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
}

/**
 * Where a member lets an editor, such as the Figma plugin, act for one of their team projects (ADR 0175).
 * The editor opens this page for its own request. The member picks the code that the editor shows from
 * three: a link that someone else sends names their request, whose code the member's editor does not show.
 */
export function PairingApprovalPage({ state }: PairingApprovalPageProps) {
	const id = useId();
	return (
		<PageLayout className="max-w-xl py-10">
			<HephaestusLogo className="h-8 w-auto" />
			<section
				aria-labelledby={`${id}-heading`}
				aria-busy={state.step === "loading"}
				className="space-y-4"
			>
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

function Step({ state }: PairingApprovalPageProps) {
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
				<QueryErrorAlert
					error={state.error}
					title="We could not load this request"
					onRetry={state.onRetry}
				/>
			);
		}
		case "unavailable": {
			return (
				<Notice title="This request is no longer open">
					A request works for 5 minutes and can be answered once. Start again in the editor.
				</Notice>
			);
		}
		case "request": {
			// A new request starts with nothing chosen: a code picked for the last one never reaches this one.
			return <RequestStep key={state.request.pairingId} {...state} />;
		}
		case "approved": {
			return (
				<Notice title={`Request approved for ${state.teamName}`}>
					{`Return to the ${HOST_KIND_LABELS[state.hostKind]}. It connects when it picks up the approval. For 60 minutes, it can then submit work to ${state.teamName} and show the team’s reviews. To end it sooner, revoke it in Settings, under Connected editors.`}
				</Notice>
			);
		}
		case "refused": {
			return (
				<Notice title="Request declined">
					{`The ${HOST_KIND_LABELS[state.hostKind]} cannot use this request. If you did not start it, you need to do nothing more.`}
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
		case "PAIRING_UNAVAILABLE": {
			// One answer covers a wrong code, an ended request and a team project the member cannot use.
			return {
				title: "This request could not be answered",
				text: "Start again in the editor.",
			};
		}
		case "ATTEMPT_LIMIT": {
			return { title: "Too many wrong codes", text: later };
		}
		case "RATE_LIMITED": {
			return { title: "Too many requests", text: later };
		}
		case "FAILED": {
			return { title: "We could not send your answer", text: "Try again." };
		}
	}
}

function RequestStep({
	request,
	pending,
	refusal,
	onApprove,
	onRefuse,
}: Extract<PairingApprovalState, { step: "request" }>) {
	const id = useId();
	const now = useNow();
	const [userCode, setUserCode] = useState<string | null>(null);
	const [teamId, setTeamId] = useState<string | null>(
		request.teams.length === 1 ? (request.teams[0]?.teamId ?? null) : null,
	);
	const team = request.teams.find((candidate) => candidate.teamId === teamId);
	const expired = now >= request.expiresAt.getTime();
	// After that one answer the page cannot tell whether the request is still open, so it offers nothing more.
	const ended = expired || refusal?.reason === "PAIRING_UNAVAILABLE";
	const busy = pending !== undefined;
	const host = HOST_KIND_LABELS[request.hostKind];
	const notice = refusal === undefined ? undefined : refusalNotice(refusal);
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
			<AlertRegion>
				{expired && (
					<Alert>
						<AlertTitle>This request has ended</AlertTitle>
						<AlertDescription>
							A request works for 5 minutes. Start again in the editor.
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{!ended && request.teams.length === 0 && (
				<Alert>
					<AlertTitle>You are not in a team project</AlertTitle>
					<AlertDescription>
						Only a current member of a team project can connect an editor. Ask a workspace admin for
						the team project’s join link.
					</AlertDescription>
				</Alert>
			)}
			{!ended && request.teams.length > 0 && (
				<>
					<p id={`${id}-codes`} className="text-sm font-medium">
						The code that the editor shows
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
						Approve only a request that you started yourself. If the editor shows none of these
						codes, decline.
					</p>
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
			<AlertRegion>
				{notice !== undefined && (
					<Alert variant="destructive">
						<AlertTitle>{notice.title}</AlertTitle>
						<AlertDescription>{notice.text}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{!ended && (
				<div className="flex flex-wrap gap-2">
					{request.teams.length > 0 && (
						<Button
							onClick={() => {
								if (team !== undefined && userCode !== null && !busy) {
									onApprove({ team, userCode });
								}
							}}
							pending={pending === "approve"}
							disabled={busy || team === undefined || userCode === null}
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
						Decline
					</Button>
				</div>
			)}
		</div>
	);
}
