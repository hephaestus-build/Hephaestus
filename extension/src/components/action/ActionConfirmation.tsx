import { CircleAlertIcon, CircleCheckIcon, CircleSlashIcon } from "lucide-react";
import type { ReactNode } from "react";
import type { Visible } from "@/domain/items/item-reference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import {
	describeRef,
	emptyScope,
	nativeText,
	richDetails,
	unavailableText,
} from "@/domain/items/ladder";
import { usePresentation } from "@/domain/items/presentation";
import { Button } from "~/components/common/Button";
import { conversationMessage } from "~/lib/conversation-copy";
import { isolated } from "~/lib/isolate-text";
import type { ActionOutcome, ActionPreview } from "~/shared/review-actions";

export type ActionConfirmationState =
	| { status: "loading" }
	| { status: "invalid"; message: string }
	| { status: "ready"; preview: ActionPreview }
	| { status: "sending"; preview: ActionPreview }
	| { status: "done"; preview: ActionPreview; outcome: ActionOutcome }
	/** The server refused, and said so: nothing happened. */
	| { status: "refused"; preview: ActionPreview; message: string }
	/** No answer came back: the request may or may not have arrived. */
	| { status: "unknown"; preview: ActionPreview };

export interface ActionConfirmationProps {
	state: ActionConfirmationState;
	onConfirm: () => void;
	/** Closes the window; before sending, it also gives up the pending change. */
	onClose: () => void;
}

/** A confirmation keeps the full host visible and has no navigation or preview controls. */
function WorkName({ reference }: { reference: Visible }) {
	const description = describeRef(reference, "placed", emptyScope);
	const { tool, note } = description;
	const server = reference.origin.host;
	const { mark: Mark, icon: Icon, ink } = usePresentation(reference);
	const name = nativeText(reference);
	const details = richDetails(description);
	return (
		<div className="flex min-w-0 flex-col gap-1 wrap-anywhere">
			<div className="flex items-start gap-1.5 font-medium">
				<Icon aria-hidden size={16} className={`mt-0.5 shrink-0 ${ink}`} />
				<bdi dir="ltr">{name}</bdi>
			</div>
			{reference.title !== undefined && reference.title !== name && <bdi>{reference.title}</bdi>}
			<div className="flex flex-wrap items-center gap-x-1.5 gap-y-1 text-xs text-muted-foreground">
				{Mark && <Mark aria-hidden size={14} className="text-foreground" />}
				<bdi>{tool}</bdi>
				{server !== undefined && <bdi dir="ltr">{server}</bdi>}
				{note && <bdi>{note}</bdi>}
				{details.map(({ text }, index) => (
					<bdi key={index}>{text}</bdi>
				))}
			</div>
		</div>
	);
}

function WorkCard({ preview }: { preview: ActionPreview }) {
	const { reference, workspace, instanceHost } = preview;
	return (
		<dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1.5 rounded-lg border border-border bg-card p-3.5 text-sm">
			<dt className="text-muted-foreground">Work</dt>
			<dd className="min-w-0">
				{isVisibleReference(reference) ? <WorkName reference={reference} /> : unavailableText}
			</dd>
			<dt className="text-muted-foreground">Workspace</dt>
			<dd className="min-w-0 break-words">
				<span dir="auto">
					{conversationMessage("workspaceOnHost", {
						workspace: workspace.displayName,
						host: instanceHost,
					})}
				</span>
			</dd>
		</dl>
	);
}

function explanation(preview: ActionPreview): string {
	const { reference } = preview;
	const noun = isVisibleReference(reference) ? reference.noun.one : "work";
	return `Hephaestus reviews this ${noun} against the practices ${isolated(preview.workspace.displayName)} follows. The workspace’s feedback mode decides whether feedback from the review reaches the developer.`;
}

function outcomeText(outcome: ActionOutcome): {
	title: string;
	body: string;
	icon: typeof CircleCheckIcon;
	tone: string;
} {
	switch (outcome.status) {
		case "SUBMITTED": {
			return {
				title: "Review requested",
				body: "The review runs in the background. You can see the checks on the page as soon as Hephaestus records them.",
				icon: CircleCheckIcon,
				tone: "text-success",
			};
		}
		case "REFUSED": {
			return {
				title: "No review started",
				body: outcome.reasonDescription ?? "Hephaestus did not start a review.",
				icon: CircleSlashIcon,
				tone: "text-muted-foreground",
			};
		}
		case "UNRECOGNIZED": {
			return {
				title: "Answer not recognized",
				body: "This version of Hephaestus does not recognize the answer. Reload the page to see whether a review started.",
				icon: CircleAlertIcon,
				tone: "text-warning",
			};
		}
	}
}

function Frame({ title, children }: { title: string; children: ReactNode }) {
	return (
		<main className="mx-auto flex min-h-dvh max-w-md flex-col gap-5 p-6">
			<header className="flex items-center gap-2 text-sm font-semibold">
				<HephaestusMark size={20} />
				Hephaestus
			</header>
			<h1 className="text-2xl type-display">{title}</h1>
			{children}
		</main>
	);
}

function Result({
	icon,
	tone,
	title,
	children,
}: {
	icon: typeof CircleCheckIcon;
	tone: string;
	title: string;
	children?: ReactNode;
}) {
	const Icon = icon;
	return (
		<section
			role="status"
			aria-label={title}
			className="flex gap-3 rounded-lg border border-border p-3.5"
		>
			<Icon aria-hidden className={`mt-0.5 size-4 shrink-0 ${tone}`} />
			<div className="flex min-w-0 flex-col gap-1">
				<h2 className="text-sm font-semibold">{title}</h2>
				{children === undefined ? null : (
					<div className="text-sm text-muted-foreground">{children}</div>
				)}
			</div>
		</section>
	);
}

/**
 * The extension's own confirmation window for a change started from a provider page. It is a top-level
 * extension page no site can frame or cover, it shows exactly what will change, read afresh from
 * Hephaestus, and it sends the change once. An answer that never came back is said as such, and there
 * is no automatic second try: the reader checks the page first.
 */
export function ActionConfirmation({ state, onConfirm, onClose }: ActionConfirmationProps) {
	if (state.status === "loading") {
		return (
			<Frame title="Request a review">
				<div className="flex flex-col gap-2" aria-hidden>
					<Skeleton className="h-4 w-3/4" />
					<Skeleton className="h-20 w-full" />
				</div>
			</Frame>
		);
	}
	if (state.status === "invalid") {
		return (
			<Frame title="Nothing to confirm">
				<Result icon={CircleSlashIcon} tone="text-muted-foreground" title="Nothing was changed">
					{state.message}
				</Result>
				<div className="flex justify-end">
					<Button variant="outline" onClick={onClose}>
						Close
					</Button>
				</div>
			</Frame>
		);
	}
	const { preview } = state;
	let result: ReactNode = null;
	if (state.status === "done") {
		const text = outcomeText(state.outcome);
		result = (
			<Result icon={text.icon} tone={text.tone} title={text.title}>
				{text.body}
			</Result>
		);
	} else if (state.status === "refused") {
		result = (
			<Result icon={CircleSlashIcon} tone="text-muted-foreground" title="Nothing was changed">
				{state.message}
			</Result>
		);
	} else if (state.status === "unknown") {
		result = (
			<Result icon={CircleAlertIcon} tone="text-warning" title="No answer from Hephaestus">
				Your request may or may not have gone through. Check the review on the page before you try
				again.
			</Result>
		);
	}
	const finished =
		state.status === "done" || state.status === "refused" || state.status === "unknown";
	return (
		<Frame title="Request a review">
			<WorkCard preview={preview} />
			{finished ? result : <p className="text-sm text-muted-foreground">{explanation(preview)}</p>}
			<div className="flex flex-wrap justify-end gap-2">
				{finished ? (
					<Button variant="outline" onClick={onClose}>
						Close
					</Button>
				) : (
					<>
						<Button variant="ghost" disabled={state.status === "sending"} onClick={onClose}>
							Cancel
						</Button>
						<Button disabled={state.status === "sending"} onClick={onConfirm}>
							{state.status === "sending" ? <Spinner /> : null}
							{state.status === "sending" ? "Requesting review…" : "Request review"}
						</Button>
					</>
				)}
			</div>
		</Frame>
	);
}
