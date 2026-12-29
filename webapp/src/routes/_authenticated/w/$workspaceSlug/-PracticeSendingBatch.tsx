import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { getPracticeSettingsOptions } from "@/api/@tanstack/react-query.gen";
import { changePracticeSending } from "@/api/sdk.gen";
import type { ChangePracticeSendingRequest, Practice } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Button } from "@/components/ui/button";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import {
	FEEDBACK_MODE_DESCRIPTIONS,
	FEEDBACK_MODE_LABELS,
	FEEDBACK_MODE_ORDER,
	type FeedbackMode,
} from "@/lib/practice-feedback-mode";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { useRefreshPractices } from "./admin/practices/-refresh-practices";

type Change = ChangePracticeSendingRequest["changes"][number];
type Choice = FeedbackMode | "workspace";

function settingsOf(practice: Practice): Change["expected"] {
	return {
		mode: practice.feedbackMode.override ?? undefined,
		workCopyEnabled: practice.feedbackMode.workCopyEnabled,
		decided: practice.sendingDecided,
	};
}

function sendingChanges(practices: readonly Practice[], choice: Choice) {
	return practices.flatMap((practice) => {
		const expected = settingsOf(practice);
		const next = {
			mode: choice === "workspace" ? undefined : choice,
			workCopyEnabled: choice === "workspace" || expected.workCopyEnabled,
			decided: true,
		};
		if (
			expected.mode === next.mode &&
			expected.workCopyEnabled === next.workCopyEnabled &&
			expected.decided
		) {
			return [];
		}
		return [
			{
				practice,
				change: {
					practiceId: practice.id,
					groupSlug: practice.groupSlug ?? undefined,
					expected,
					next,
				} satisfies Change,
			},
		];
	});
}

function workCopy(
	settings: Change["expected"],
	defaults: { defaultFeedbackMode: FeedbackMode; workCopyEnabled: boolean },
) {
	return (
		settings.decided &&
		(settings.mode ?? defaults.defaultFeedbackMode) === "AUTOMATIC" &&
		defaults.workCopyEnabled &&
		(settings.mode == null || settings.workCopyEnabled)
	);
}
function modeOf(settings: Change["expected"], fallback: FeedbackMode | undefined) {
	if (!settings.decided) {
		return "Not sending yet";
	}
	if (settings.mode != null) {
		return FEEDBACK_MODE_LABELS[settings.mode];
	}
	return fallback === undefined
		? "Workspace default"
		: `${FEEDBACK_MODE_LABELS[fallback]} · Workspace default`;
}

export function usePracticeSendingBatch(workspaceSlug: string) {
	const refresh = useRefreshPractices(workspaceSlug);
	const [subject, setSubject] = useState<readonly Practice[] | null>(null);
	const [undo, setUndo] = useState<ChangePracticeSendingRequest | null>(null);
	const [choice, setChoice] = useState<Choice>("workspace");
	const defaults = useQuery({
		...getPracticeSettingsOptions({ path: { workspaceSlug }, ...inlinePasskey }),
		enabled: subject !== null,
	});
	const mutation = useMutation({
		mutationFn: async ({ body }: { body: ChangePracticeSendingRequest; applying: boolean }) =>
			changePracticeSending({
				path: { workspaceSlug },
				body,
				...inlinePasskey,
				throwOnError: true,
			}),
		onSuccess: async (_answer, { body, applying }) => {
			setUndo(
				applying
					? {
							settingsEtag: body.settingsEtag,
							changes: body.changes.map((change) => ({
								...change,
								expected: change.next,
								next: change.expected,
							})),
						}
					: null,
			);
			await refresh();
		},
		onError: (error) =>
			toast.error("We could not change sending", { description: problemDetailOf(error) }),
	});
	const changes = sendingChanges(subject ?? [], choice);
	return {
		open: (practices: readonly Practice[]) => {
			setChoice("workspace");
			setSubject(practices);
		},
		pending: mutation.isPending,
		undo: undo !== null && (
			<div className="flex flex-wrap items-center gap-2 text-sm" role="status">
				<p>
					Changed sending for {undo.changes.length}{" "}
					{undo.changes.length === 1 ? "practice" : "practices"}.
				</p>
				<Button
					variant="outline"
					pending={mutation.isPending}
					onClick={() => mutation.mutate({ body: undo, applying: false })}
				>
					Undo sending changes
				</Button>
			</div>
		),
		dialog: (
			<ConfirmDialog
				subject={subject}
				title={(practices) =>
					`Change sending for all ${practices.length} ${practices.length === 1 ? "practice" : "practices"}?`
				}
				description="This changes the listed practices. Practices added later keep their setting or follow the workspace default."
				details={() => (
					<div className="space-y-3">
						<RadioGroup value={choice} onValueChange={setChoice} aria-label="Sending mode">
							<RadioGroupCard value="workspace">Workspace default</RadioGroupCard>
							{FEEDBACK_MODE_ORDER.map((mode) => (
								<RadioGroupCard key={mode} value={mode}>
									{FEEDBACK_MODE_LABELS[mode]}
								</RadioGroupCard>
							))}
						</RadioGroup>
						{choice !== "workspace" && (
							<p className="text-sm text-muted-foreground">{FEEDBACK_MODE_DESCRIPTIONS[choice]}</p>
						)}
						{defaults.isError && (
							<Button
								variant="outline"
								onClick={() => {
									void defaults.refetch();
								}}
							>
								Retry loading workspace settings
							</Button>
						)}
						{defaults.isPending && <p role="status">Loading workspace settings…</p>}
						{defaults.isSuccess && changes.length === 0 && (
							<p className="text-sm">No practices would change.</p>
						)}
						{defaults.isSuccess && changes.length > 0 && (
							<ul
								className="max-h-52 space-y-2 overflow-auto text-sm"
								aria-label="Practices that will change"
							>
								{changes.map(({ practice, change }) => (
									<li key={practice.id}>
										<strong>{practice.currentVersion.name ?? practice.slug}</strong> ·{" "}
										{modeOf(change.expected, practice.feedbackMode.effective)} →{" "}
										{modeOf(change.next, defaults.data.defaultFeedbackMode)}
										{workCopy(change.expected, defaults.data) !==
											workCopy(change.next, defaults.data) && (
											<p>
												{workCopy(change.next, defaults.data)
													? "Start posting feedback on the work"
													: "Stop posting feedback on the work"}
											</p>
										)}
									</li>
								))}
							</ul>
						)}
					</div>
				)}
				detailsPending={!defaults.isSuccess || changes.length === 0 || mutation.isPending}
				confirmLabel="Apply sending changes"
				confirmVariant="default"
				onConfirm={() => {
					if (defaults.isSuccess) {
						mutation.mutate({
							body: {
								settingsEtag: defaults.data.etag,
								changes: changes.map(({ change }) => change),
							},
							applying: true,
						});
					}
				}}
				onClose={() => setSubject(null)}
			/>
		),
	};
}
