import { CircleHelp, CirclePlay, OctagonX, Volume2, VolumeX } from "lucide-react";
import { type SubmitEvent, useState } from "react";

import type { EmergencyStop, SilentMode } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertDescription } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

import { ResumeDialog, StopDialog } from "./EmergencyStopDialogs";
import { silentModeActor } from "./silent-mode-actor";

const RELEASE_CONFIRM_WORD = "turn off";

const MODES = {
	unknown: { label: "Unknown", Icon: CircleHelp, badge: "secondary", text: undefined },
	live: {
		label: "Live",
		Icon: Volume2,
		badge: "success",
		text: "Reviews run, and each workspace’s delivery settings apply.",
	},
	silent: {
		label: "Silent",
		Icon: VolumeX,
		badge: "destructive",
		text: "Hephaestus posts nothing to GitHub, GitLab, or Slack and sends no email. Reviews continue and still count toward AI budgets. Silent mode stays on until an admin turns it off.",
	},
	stopped: {
		label: "Stopped",
		Icon: OctagonX,
		badge: "destructive",
		text: "No reviews run, conversations are paused, and nothing is sent. New reviews wait. Silent mode is on too. When you resume, it stays on until an admin turns it off.",
	},
} as const;

function operatingMode(stop: EmergencyStop | undefined, silentMode: SilentMode | undefined) {
	if (stop?.engaged === true) {
		return "stopped";
	}
	if (stop === undefined || silentMode === undefined) {
		return "unknown";
	}
	return silentMode.engaged ? "silent" : "live";
}

export interface OperatingModeCardProps {
	/** Undefined when it is not read, for example because the read fails. Silent mode can be turned on without it, and not turned off. */
	silentMode: SilentMode | undefined;
	/** Undefined when it is not read. Hephaestus can be stopped without it, and not resumed. */
	stop: EmergencyStop | undefined;
	/** The account that reads the page, so that the text can say "you". */
	readerId: string | undefined;
	/** The first read has not answered yet. */
	reading?: boolean;
	/** Silent mode is changing. */
	pending: boolean;
	/** The emergency stop is changing. */
	stopPending: boolean;
	/** The state is the last known one: the latest read failed. */
	releaseDisabled?: boolean;
	/** Call `onSaved` when silent mode is on: the dialog closes. After a failure it stays, with the typed reason. */
	onEngage: (reason: string | undefined, onSaved: () => void) => void;
	/** Call `close` when silent mode is off, or when a refusal opens another dialog. Otherwise the dialog stays. */
	onRelease: (close: () => void) => void;
	/** Call `close` when Hephaestus is stopped. After a failure the dialog stays. */
	onStop: (close: () => void) => void;
	/** Call `close` when Hephaestus works again, or when a refusal opens another dialog. */
	onResume: (close: () => void) => void;
}

export function OperatingModeCard({
	silentMode,
	stop,
	readerId,
	reading = false,
	pending,
	stopPending,
	releaseDisabled = false,
	onEngage,
	onRelease,
	onStop,
	onResume,
}: OperatingModeCardProps) {
	const mode = operatingMode(stop, silentMode);
	const { label, Icon, badge, text } = MODES[mode];
	const braked = mode === "silent" || mode === "stopped";
	const [engageOpen, setEngageOpen] = useState(false);
	// An admin confirms the state that they saw. When it changes, the dialog closes and they look again.
	const [releasing, setReleasing] = useState<string>();
	const [stopOpen, setStopOpen] = useState(false);
	const [resuming, setResuming] = useState<string>();
	const [reason, setReason] = useState("");
	const [confirmWord, setConfirmWord] = useState("");
	const [mismatch, setMismatch] = useState(false);

	const openEngage = () => {
		setReason("");
		setEngageOpen(true);
	};
	const openRelease = () => {
		setConfirmWord("");
		setMismatch(false);
		setReleasing(silentMode?.etag);
	};

	const confirmRelease = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (releaseDisabled) {
			return;
		}
		if (confirmWord.trim() !== RELEASE_CONFIRM_WORD) {
			setMismatch(true);
			return;
		}
		onRelease(() => setReleasing(undefined));
	};

	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<Icon
								className={braked ? "size-4 text-destructive" : "size-4 text-muted-foreground"}
								aria-hidden
							/>
							Operating mode
						</h2>
					}
				/>
				<CardDescription>
					Silent mode holds back everything that Hephaestus sends. An emergency stop also ends its
					reviews and model calls. Both apply to all workspaces.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-2">
				<div className="flex flex-wrap items-center gap-2">
					<Badge variant={badge}>{mode === "unknown" && reading ? "Checking…" : label}</Badge>
					{mode === "stopped" && stop?.stoppedAt ? (
						<span className="text-sm text-muted-foreground">
							stopped <RelativeTime value={stop.stoppedAt} />
						</span>
					) : null}
					{mode !== "stopped" && silentMode ? (
						<SilentModeChange silentMode={silentMode} readerId={readerId} />
					) : null}
				</div>
				{text === undefined ? null : <p className="text-sm">{text}</p>}
				{mode === "silent" && hasText(silentMode?.reason) ? (
					<p className="text-sm text-muted-foreground">Reason: “{silentMode.reason}”</p>
				) : null}
			</CardContent>
			<CardFooter className="flex-wrap gap-2">
				{mode === "silent" && (
					<Button
						pending={pending}
						variant="outline"
						onClick={openRelease}
						disabled={pending || releaseDisabled}
					>
						<Volume2 aria-hidden />
						Turn off silent mode…
					</Button>
				)}
				{mode === "stopped" && (
					<Button
						pending={stopPending}
						variant="outline"
						onClick={() => setResuming(stop?.etag)}
						disabled={stopPending || releaseDisabled}
					>
						<CirclePlay aria-hidden />
						Resume Hephaestus…
					</Button>
				)}
				{(!braked || releaseDisabled) && (
					<Button pending={pending} variant="destructive-outline" onClick={openEngage}>
						<VolumeX aria-hidden />
						Turn on silent mode…
					</Button>
				)}
				{(mode !== "stopped" || releaseDisabled) && (
					<Button
						pending={stopPending}
						variant="destructive-outline"
						onClick={() => setStopOpen(true)}
					>
						<OctagonX aria-hidden />
						Stop Hephaestus…
					</Button>
				)}
			</CardFooter>

			<StopDialog
				open={stopOpen}
				onOpenChange={setStopOpen}
				pending={stopPending}
				onConfirm={() => onStop(() => setStopOpen(false))}
			/>
			<ResumeDialog
				open={mode === "stopped" && resuming !== undefined && resuming === stop?.etag}
				onOpenChange={(open) => {
					if (!open) {
						setResuming(undefined);
					}
				}}
				pending={stopPending}
				unverified={releaseDisabled}
				onConfirm={() => onResume(() => setResuming(undefined))}
			/>

			<Dialog open={engageOpen} onOpenChange={setEngageOpen}>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Turn on silent mode</DialogTitle>
						<DialogDescription>
							Hephaestus will stop sending feedback, replies, reactions, and messages to GitHub,
							GitLab, and Slack across all workspaces. It will also stop sending email. Reviews will
							still use AI budgets and save observations. Hephaestus will never post feedback
							withheld during silent mode.
						</DialogDescription>
					</DialogHeader>
					<Field>
						<FieldLabel>Why are you silencing the instance?</FieldLabel>
						<Textarea
							value={reason}
							onChange={(event) => setReason(event.target.value)}
							placeholder="e.g. Investigating incident #42, bad feedback going out"
							maxLength={500}
							rows={3}
						/>
						<FieldDescription>
							Instance admins see this reason in the banner and audit log.
						</FieldDescription>
					</Field>
					<DialogFooter>
						<DialogClose render={<Button variant="outline" disabled={pending} />}>
							Cancel
						</DialogClose>
						<Button
							pending={pending}
							variant="destructive"
							onClick={() =>
								onEngage(reason.trim() === "" ? undefined : reason.trim(), () =>
									setEngageOpen(false),
								)
							}
						>
							<VolumeX aria-hidden />
							Turn on silent mode
						</Button>
					</DialogFooter>
				</DialogContent>
			</Dialog>

			<AlertDialog
				open={mode === "silent" && releasing !== undefined && releasing === silentMode?.etag}
				onOpenChange={(open) => {
					if (!open) {
						setReleasing(undefined);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Turn off silent mode?</AlertDialogTitle>
						<AlertDialogDescription>
							All workspace delivery settings take effect immediately. The next review can post
							feedback, and Slack messages and email can go out again. Hephaestus will not send
							anything it withheld. Check that you fixed the original problem before you continue.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{releaseDisabled ? (
						<Alert variant="destructive">
							<AlertDescription>
								We could not verify the current settings. Keep silent mode on, reload the page, and
								try again.
							</AlertDescription>
						</Alert>
					) : null}
					<form onSubmit={confirmRelease} className="grid gap-4">
						<Field invalid={mismatch}>
							<FieldLabel>
								Enter <span className="font-mono font-medium">{RELEASE_CONFIRM_WORD}</span> to
								confirm
							</FieldLabel>
							<Input
								value={confirmWord}
								disabled={pending || releaseDisabled}
								onChange={(event) => {
									setConfirmWord(event.target.value);
									setMismatch(false);
								}}
								autoComplete="off"
								autoCapitalize="off"
								spellCheck={false}
							/>
							{mismatch && (
								<FieldError match>
									That does not match. Enter “{RELEASE_CONFIRM_WORD}” exactly.
								</FieldError>
							)}
						</Field>
						<AlertDialogFooter>
							<AlertDialogCancel>Keep silent mode on</AlertDialogCancel>
							<AlertDialogAction
								pending={pending}
								type="submit"
								variant="destructive"
								disabled={pending || releaseDisabled}
							>
								Turn off silent mode
							</AlertDialogAction>
						</AlertDialogFooter>
					</form>
				</AlertDialogContent>
			</AlertDialog>
		</Card>
	);
}

function SilentModeChange({
	silentMode,
	readerId,
}: {
	silentMode: SilentMode;
	readerId: string | undefined;
}) {
	const actor = silentModeActor(silentMode, readerId);
	if (actor === undefined && !silentMode.changedAt) {
		return null;
	}
	return (
		<span className="text-sm text-muted-foreground">
			{silentMode.engaged ? "silent mode turned on" : "silent mode last changed"}
			{actor === undefined ? "" : ` by ${actor}`}
			{silentMode.changedAt ? (
				<>
					{" "}
					<RelativeTime value={silentMode.changedAt} />
				</>
			) : null}
		</span>
	);
}
