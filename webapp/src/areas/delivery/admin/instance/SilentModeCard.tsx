import { Volume2, VolumeX } from "lucide-react";
import { type SubmitEvent, useState } from "react";

import type { SilentMode } from "@/api/types.gen";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { DocLink } from "@/components/patterns/details/DocLink";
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

import { silentModeActor } from "./silent-mode-actor";

const RELEASE_CONFIRM_WORD = "turn off";
const SILENT_MODE_EFFECT =
	"Silent mode holds back comments, Slack replies, email, and automatic GitLab token rotation and revocation. Reviews, sync, feedback in Hephaestus, and model costs continue.";

export interface SilentModeCardProps {
	/** Undefined when it is not read, for example because the read fails. Silent mode can be turned on without it, and not turned off. */
	silentMode: SilentMode | undefined;
	/** The account that reads the page, so that the text can say "you". */
	readerId: string | undefined;
	/** The first read has not answered yet. */
	reading?: boolean;
	pending: boolean;
	/** The state is the last known one: the latest read failed. */
	releaseDisabled?: boolean;
	/** Call `onSaved` when silent mode is on: the dialog closes. After a failure it stays, with the typed reason. */
	onEngage: (reason: string | undefined, onSaved: () => void) => void;
	/** Call `close` when silent mode is off, or when a refusal opens another dialog. Otherwise the dialog stays. */
	onRelease: (close: () => void) => void;
}

export function SilentModeCard({
	silentMode,
	readerId,
	reading = false,
	pending,
	releaseDisabled = false,
	onEngage,
	onRelease,
}: SilentModeCardProps) {
	const engaged = silentMode?.engaged ?? false;
	const actor = silentMode && silentModeActor(silentMode, readerId);
	const changedAt = silentMode?.changedAt;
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

	const engage = (
		<Button
			size={engaged ? "default" : "sm"}
			pending={pending}
			variant="destructive-outline"
			onClick={openEngage}
		>
			<VolumeX aria-hidden />
			Turn on silent mode…
		</Button>
	);
	return (
		<Card flush={!engaged}>
			{engaged ? (
				<>
					<CardHeader>
						<CardTitle
							className="flex items-center gap-2"
							render={
								<h2>
									<VolumeX className="size-4 text-destructive" aria-hidden />
									Silent mode
								</h2>
							}
						/>
						<CardDescription>{SILENT_MODE_EFFECT}</CardDescription>
					</CardHeader>
					<CardContent className="space-y-2">
						<div className="flex flex-wrap items-center gap-2">
							<SilentModeBadge engaged={silentMode?.engaged} reading={reading} />
							{silentMode && (actor !== undefined || silentMode.changedAt) ? (
								<span className="text-sm text-muted-foreground">
									turned on
									{actor === undefined ? "" : ` by ${actor}`}
									{silentMode.changedAt ? (
										<>
											{" "}
											<RelativeTime value={silentMode.changedAt} />
										</>
									) : null}
								</span>
							) : null}
						</div>
						{hasText(silentMode?.reason) ? (
							<p className="text-sm text-muted-foreground">Reason: “{silentMode.reason}”</p>
						) : null}
					</CardContent>
					<CardFooter className="flex-wrap gap-2">
						<Button
							pending={pending}
							variant="outline"
							onClick={openRelease}
							disabled={pending || releaseDisabled}
						>
							<Volume2 aria-hidden />
							Turn off silent mode…
						</Button>
						{releaseDisabled && engage}
						<DocLink doc="verifySilentMode">How to verify silent mode</DocLink>
					</CardFooter>
				</>
			) : (
				<div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2 sm:px-6">
					<div className="flex items-center gap-2">
						<CardTitle
							className="flex items-center gap-2"
							render={
								<h2>
									<Volume2 className="size-4 text-muted-foreground" aria-hidden />
									Silent mode
								</h2>
							}
						/>
						<SilentModeBadge engaged={silentMode?.engaged} reading={reading} />
						{(actor !== undefined || changedAt !== undefined) && (
							<InfoTip
								label={`Silent mode last changed${actor === undefined ? "" : ` by ${actor}`}`}
							>
								<p>
									Last changed{actor === undefined ? "" : ` by ${actor}`}
									{changedAt && (
										<>
											{" "}
											<RelativeTime value={changedAt} />
										</>
									)}
									.
								</p>
							</InfoTip>
						)}
					</div>
					{engage}
				</div>
			)}

			<Dialog open={engageOpen} onOpenChange={setEngageOpen}>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Turn on silent mode</DialogTitle>
						<DialogDescription>
							{SILENT_MODE_EFFECT} Hephaestus will never post feedback withheld during silent mode.
						</DialogDescription>
					</DialogHeader>
					<DocLink doc="verifySilentMode">How to verify silent mode</DocLink>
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
				open={engaged && releasing !== undefined && releasing === silentMode?.etag}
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

function SilentModeBadge({ engaged, reading }: { engaged: boolean | undefined; reading: boolean }) {
	if (engaged === undefined) {
		return <Badge variant="secondary">{reading ? "Checking…" : "Unknown"}</Badge>;
	}
	return engaged ? <Badge variant="destructive">On</Badge> : <Badge variant="success">Off</Badge>;
}
