import { Volume2, VolumeX } from "lucide-react";
import { type SubmitEvent, useState } from "react";

import type { InstanceSettings } from "@/api/types.gen";
import { RelativeTime } from "@/components/common/RelativeTime";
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

const RELEASE_CONFIRM_WORD = "turn off";

export interface SilentModeCardProps {
	/** Undefined when it is not read, for example because the read fails. Silent mode can be turned on without it, and not turned off. */
	settings: InstanceSettings | undefined;
	/** The first read of the settings has not answered yet. */
	reading?: boolean;
	pending: boolean;
	/** The settings are the last known ones: the latest read failed. */
	releaseDisabled?: boolean;
	/** Call `onSaved` when silent mode is on: the dialog closes. After a failure it stays, with the typed reason. */
	onEngage: (reason: string | undefined, onSaved: () => void) => void;
	/** Call `close` when silent mode is off, or when a refusal opens another dialog. Otherwise the dialog stays. */
	onRelease: (close: () => void) => void;
}

export function SilentModeCard({
	settings,
	reading = false,
	pending,
	releaseDisabled = false,
	onEngage,
	onRelease,
}: SilentModeCardProps) {
	const engaged = settings?.silentModeEngaged ?? false;
	const [engageOpen, setEngageOpen] = useState(false);
	// An admin confirms the state that they saw. When it changes, the dialog closes and they look again.
	const [releasing, setReleasing] = useState<string>();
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
		setReleasing(settings?.etag);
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
				<CardTitle className="flex items-center gap-2">
					{engaged ? (
						<VolumeX className="size-4 text-destructive" aria-hidden />
					) : (
						<Volume2 className="size-4 text-muted-foreground" aria-hidden />
					)}
					Silent mode
				</CardTitle>
				<CardDescription>
					The instance-wide emergency brake. While it is on, Hephaestus posts no feedback, replies
					or messages to GitHub, GitLab or Slack from any workspace, and sends no email. Workspace
					settings stay as they are and apply again the moment you turn silent mode off.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-2">
				<div className="flex flex-wrap items-center gap-2">
					<SilentModeBadge engaged={settings?.silentModeEngaged} reading={reading} />
					{settings?.silentModeChangedByAccountId != null || settings?.silentModeChangedAt ? (
						<span className="text-sm text-muted-foreground">
							{engaged ? "turned on" : "last changed"}
							{settings.silentModeChangedByAccountId == null
								? ""
								: ` by account #${settings.silentModeChangedByAccountId}`}
							{settings.silentModeChangedAt ? (
								<>
									{" "}
									<RelativeTime value={settings.silentModeChangedAt} />
								</>
							) : null}
						</span>
					) : null}
				</div>
				{engaged && hasText(settings?.silentModeReason) ? (
					<p className="text-sm text-muted-foreground">Reason: “{settings.silentModeReason}”</p>
				) : null}
			</CardContent>
			<CardFooter className="flex-wrap gap-2">
				{engaged && (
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
				{(!engaged || releaseDisabled) && (
					<Button pending={pending} variant="destructive-outline" onClick={openEngage}>
						<VolumeX aria-hidden />
						Turn on silent mode…
					</Button>
				)}
			</CardFooter>

			<Dialog open={engageOpen} onOpenChange={setEngageOpen}>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Turn on silent mode</DialogTitle>
						<DialogDescription>
							Nothing will be posted to GitHub, GitLab or Slack from any workspace, and no email
							goes out. This includes feedback on pull requests and merge requests, Slack messages,
							and the acknowledgement reaction. Reviews keep running and keep costing AI budget.
							Their observations are saved and their feedback is marked withheld. Anything withheld
							while silent mode is on is never posted, not even after you turn silent mode off.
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
							Shown on the banner to every admin, and recorded in the audit log.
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
				open={engaged && releasing !== undefined && releasing === settings?.etag}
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
							Hephaestus posts feedback on pull requests and merge requests again, and Slack
							messages and email go out. This applies to every workspace, immediately. Anything
							withheld while silent mode was on stays withheld. Turning it off does not post it. If
							a bad review is what prompted this, check that it is fixed first: the next completed
							review posts its feedback.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{releaseDisabled ? (
						<Alert variant="destructive">
							<AlertDescription>
								The current settings could not be verified. Keep silent mode on, reload the page,
								and try again.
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

function SilentModeBadge({ engaged, reading }: { engaged: boolean | undefined; reading: boolean }) {
	if (engaged === undefined) {
		return <Badge variant="secondary">{reading ? "Checking…" : "Unknown"}</Badge>;
	}
	return engaged ? <Badge variant="destructive">On</Badge> : <Badge variant="success">Off</Badge>;
}
