import { FlagIcon } from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";

import type { FeedbackFlagReader, OwnFeedbackFlag } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

type ReaderPreview =
	| { status: "loading" }
	| { status: "error"; retry: () => void }
	| { status: "ready"; readers: FeedbackFlagReader[] };

export interface FeedbackFlagActionProps {
	current?: OwnFeedbackFlag | null;
	open: boolean;
	preview?: ReaderPreview;
	pending?: boolean;
	error?: string;
	withdrawn?: boolean;
	onOpenChange: (open: boolean) => void;
	onSend: (note: string | undefined, readerIds: string[]) => void;
	onWithdraw: () => void;
}

const names = new Intl.ListFormat("en", { style: "long", type: "conjunction" });

export function FeedbackFlagAction({
	current,
	open,
	preview,
	pending = false,
	error,
	withdrawn = false,
	onOpenChange,
	onSend,
	onWithdraw,
}: FeedbackFlagActionProps) {
	const regionId = useId();
	const buttonId = useId();
	const trigger = useRef<HTMLButtonElement>(null);
	const resultLine = useRef<HTMLParagraphElement>(null);
	const focusAfter = useRef<"send" | "withdraw" | undefined>(undefined);
	const [confirmWithdrawal, setConfirmWithdrawal] = useState(false);
	const sent = current != null;
	useEffect(() => {
		if (hasText(error)) {
			focusAfter.current = undefined;
		} else if (focusAfter.current === "send" && sent) {
			resultLine.current?.focus();
			focusAfter.current = undefined;
		} else if (focusAfter.current === "withdraw" && !sent) {
			(trigger.current ?? resultLine.current)?.focus();
			focusAfter.current = undefined;
		}
	}, [error, sent]);
	if (current != null) {
		return (
			<div className="flex flex-col items-start gap-2 text-sm">
				<p className="font-medium" ref={resultLine} tabIndex={-1}>
					Sent to {names.format(current.readers)}
				</p>
				{hasText(current.note) && <p className="break-words whitespace-pre-wrap">{current.note}</p>}
				{hasText(error) && (
					<p role="alert" className="text-destructive">
						{error}
					</p>
				)}
				<Button
					variant="outline"
					size="sm"
					pending={pending}
					onClick={() => {
						focusAfter.current = "withdraw";
						setConfirmWithdrawal(withdrawn);
						onWithdraw();
					}}
				>
					{pending ? "Withdrawing…" : "Withdraw flag"}
				</Button>
			</div>
		);
	}
	if (withdrawn) {
		return confirmWithdrawal ? (
			<p className="text-sm" ref={resultLine} tabIndex={-1}>
				Flag withdrawn
			</p>
		) : null;
	}
	return (
		<div className="flex flex-col items-start gap-2">
			<Button
				id={buttonId}
				ref={trigger}
				variant="quiet"
				size="sm"
				aria-expanded={open}
				aria-controls={open ? regionId : undefined}
				onClick={() => onOpenChange(!open)}
			>
				<FlagIcon aria-hidden />
				Something’s wrong
			</Button>
			{open && (
				<FlagForm
					id={regionId}
					labelledBy={buttonId}
					preview={preview}
					error={error}
					pending={pending}
					onSend={(note, readerIds) => {
						focusAfter.current = "send";
						onSend(note, readerIds);
					}}
					onSkip={() => {
						trigger.current?.focus();
						onOpenChange(false);
					}}
				/>
			)}
		</div>
	);
}

function FlagForm({
	id,
	labelledBy,
	preview,
	error,
	pending = false,
	onSend,
	onSkip,
}: Pick<FeedbackFlagActionProps, "preview" | "error" | "pending" | "onSend"> & {
	id: string;
	labelledBy: string;
	onSkip: () => void;
}) {
	const fieldId = useId();
	const reasonId = useId();
	const [note, setNote] = useState("");
	const readers = preview?.status === "ready" ? preview.readers : [];
	const canSend = readers.length > 0 && !pending;
	return (
		<form
			id={id}
			aria-labelledby={labelledBy}
			className="flex w-full min-w-0 flex-col gap-2.5 border-t pt-3"
			onSubmit={(event) => {
				event.preventDefault();
				if (canSend) {
					onSend(
						note.trim() || undefined,
						readers.map((reader) => reader.id),
					);
				}
			}}
		>
			{hasText(error) && (
				<p role="alert" className="text-sm text-destructive">
					{error}
				</p>
			)}
			<div id={reasonId} aria-live="polite" className="text-sm">
				{(preview === undefined || preview.status === "loading") && (
					<>
						<span className="sr-only">Checking who can read your flag</span>
						<Skeleton className="h-4 w-44" />
					</>
				)}
				{preview?.status === "error" && (
					<div className="flex flex-wrap items-center gap-2">
						<p>We could not check who can read your flag.</p>
						<Button variant="outline" size="sm" onClick={() => preview.retry()}>
							Try again
						</Button>
					</div>
				)}
				{preview?.status === "ready" &&
					(readers.length > 0 ? (
						<div className="space-y-1">
							<p>These workspace admins can read your flag and note.</p>
							<ul aria-label="Readers" className="list-inside list-disc">
								{readers.map((reader) => (
									<li key={reader.id}>{reader.self ? "You" : reader.name}</li>
								))}
							</ul>
						</div>
					) : (
						<p>No workspace admins can read this flag.</p>
					))}
			</div>
			<Label htmlFor={fieldId}>Note (optional)</Label>
			<Textarea
				id={fieldId}
				value={note}
				maxLength={2000}
				readOnly={pending}
				onChange={(event) => setNote(event.target.value)}
			/>
			<div className="flex flex-wrap items-center justify-end gap-2">
				<Button variant="outline" disabled={pending} onClick={onSkip}>
					Skip
				</Button>
				<Button
					type="submit"
					variant="highlight"
					pending={pending}
					disabled={!canSend && !pending}
					focusableWhenDisabled
					aria-describedby={reasonId}
				>
					{pending ? "Sending…" : "Send"}
				</Button>
			</div>
		</form>
	);
}
