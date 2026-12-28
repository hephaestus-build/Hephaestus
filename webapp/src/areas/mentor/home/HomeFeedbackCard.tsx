import { useState, type ReactNode } from "react";

import { Circle, CircleCheck, CircleDot } from "lucide-react";
import type { FeedbackResolution, FeedbackUsefulness, PracticePageFeedback } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import type { PanelState } from "@/lib/panel-state";

const answers: Record<string, string> = {
	ADDRESSED: "You marked this as fixed",
	NOT_APPLICABLE: "You said this does not fit your work",
	DISAGREE: "You disagreed",
};

const feedbackStatus = {
	new: { label: "New", icon: CircleDot, badgeVariant: "default", description: "New feedback." },
	open: {
		label: "Open",
		icon: Circle,
		badgeVariant: "outline",
		description: "You can answer this feedback.",
	},
	closed: {
		label: "Closed",
		icon: CircleCheck,
		badgeVariant: "secondary",
		description: "This feedback is closed.",
	},
} satisfies StatusDefs<"new" | "open" | "closed">;

interface FeedbackCardRow {
	workspace: { name: string };
	feedback: { id: string; headline: string; practice: string; open: boolean; isNew: boolean };
}

export interface HomeFeedbackCardProps {
	row: FeedbackCardRow;
	showWorkspace: boolean;
	open: boolean;
	onOpen: () => void;
	state?: PanelState<{ card: PracticePageFeedback }>;
	pending?: boolean;
	why?: ReactNode;
	discuss?: ReactNode;
	reviewAgain?: ReactNode;
	cleanWork?: ReactNode;
	points?: ReactNode;
	copy?: ReactNode;
	onAnswer?: (answer: FeedbackResolution, note?: string) => Promise<boolean>;
	onUndo?: () => void;
	onRate?: (rating: FeedbackUsefulness, note?: string) => Promise<boolean>;
}

export function HomeFeedbackCard({
	row,
	showWorkspace,
	open,
	onOpen,
	state,
	pending,
	why,
	discuss,
	reviewAgain,
	cleanWork,
	points,
	copy,
	onAnswer,
	onUndo,
	onRate,
}: HomeFeedbackCardProps) {
	const { feedback, workspace } = row;
	const [draft, setDraft] = useState<"DISAGREE" | "NOT_APPLICABLE" | "HELPFUL" | "NOT_HELPFUL">();
	const card = state?.status === "ready" ? state.card : undefined;
	const response = card?.response;
	const status = response?.resolution;
	const standing = feedback.open ? feedbackStatus.open : feedbackStatus.closed;
	const badge = feedback.isNew ? feedbackStatus.new : standing;
	const writable = card?.kind === "FEEDBACK" && !card.withdrawn && card.readAt !== null;
	const canAnswer = writable && status === undefined && card.closedAt === null;
	return (
		<article id={feedback.id} className="overflow-hidden rounded-lg border bg-card">
			<Collapsible open={open} onOpenChange={onOpen}>
				<CollapsibleTrigger className="flex w-full items-center justify-between gap-3 p-3.5 text-start text-sm hover:bg-muted/50 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
					<span className="min-w-0 grow">
						<span className="block font-semibold wrap-anywhere">{feedback.headline}</span>
						<span className="mt-1 block text-xs font-normal text-muted-foreground">
							{feedback.practice}
							{showWorkspace ? ` · ${workspace.name}` : ""}
						</span>
					</span>
					<StatusBadge def={badge} />
				</CollapsibleTrigger>
				<CollapsibleContent>
					<div
						aria-busy={state?.status === "loading"}
						className="space-y-3 border-t px-3.5 py-3 text-sm"
					>
						{state?.status === "loading" && (
							<p className="text-muted-foreground">Opening feedback…</p>
						)}
						{state?.status === "error" && (
							<QueryErrorAlert
								title="We could not open this feedback"
								error={state.error}
								pending={state.pending}
								onRetry={state.onRetry}
							/>
						)}
						{card?.withdrawn === true && <p>This feedback was withdrawn.</p>}
						{card && !card.withdrawn && (
							<>
								{card.body !== null && (
									<div className={UNTRUSTED_MARKDOWN_PROSE}>
										<UntrustedMarkdown>{card.body}</UntrustedMarkdown>
									</div>
								)}
								{points}
								{card.nextStep !== null && (
									<div className="rounded-md bg-muted/50 p-3">{card.nextStep}</div>
								)}
								{status !== undefined && <p>{answers[status]}</p>}
								{cleanWork}
								<div className="flex flex-wrap items-center gap-2">
									{canAnswer && (
										<Button
											size="sm"
											pending={pending}
											onClick={() => {
												void onAnswer?.("ADDRESSED");
											}}
										>
											I fixed this
										</Button>
									)}
									{status === "ADDRESSED" && reviewAgain}
									{why}
									{discuss}
									{onUndo && status !== undefined && writable && (
										<Button size="sm" variant="ghost" pending={pending} onClick={onUndo}>
											Undo
										</Button>
									)}
									{canAnswer && (
										<details className="text-sm">
											<summary className="cursor-pointer rounded-sm text-muted-foreground">
												Not right?
											</summary>
											<div className="mt-1 flex flex-wrap gap-1">
												<Button
													size="sm"
													variant="ghost"
													onClick={() => setDraft("NOT_APPLICABLE")}
												>
													Does not fit my work
												</Button>
												<Button size="sm" variant="ghost" onClick={() => setDraft("DISAGREE")}>
													Disagree
												</Button>
											</div>
										</details>
									)}
								</div>
								{writable && (
									<div className="flex flex-wrap items-center gap-1 border-t pt-2">
										{response?.usefulness !== undefined && (
											<span className="text-muted-foreground">
												{response.usefulness === "HELPFUL"
													? "You rated this helpful"
													: "You rated this not helpful"}
											</span>
										)}
										<Button size="sm" variant="ghost" onClick={() => setDraft("HELPFUL")}>
											Helpful
										</Button>
										<Button size="sm" variant="ghost" onClick={() => setDraft("NOT_HELPFUL")}>
											Not helpful
										</Button>
									</div>
								)}
								{draft && (
									<FeedbackResponseForm
										key={draft}
										name="Your response"
										label={draft === "DISAGREE" ? "Why do you disagree?" : "Anything to add?"}
										submitLabel="Save response"
										placeholder="Private note"
										pending={pending}
										onCancel={() => setDraft(undefined)}
										onSave={(note) => {
											const saved =
												draft === "HELPFUL" || draft === "NOT_HELPFUL"
													? onRate?.(draft, note)
													: onAnswer?.(draft, note);
											void saved?.then((success) => {
												if (success) {
													setDraft(undefined);
												}
											});
										}}
									/>
								)}
								{copy}
							</>
						)}
					</div>
				</CollapsibleContent>
			</Collapsible>
		</article>
	);
}
