import type { ChangeDetails } from "@ui-sdk/core";
import { type ReactNode, useId } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { Badge } from "@/components/ui/badge";
import { Field, FieldDescription, FieldError } from "@/components/ui/field";
import { RadioGroup, RadioGroupCard, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";

import { MEMBER_AI_CHOICE_DEFS, type MemberAiChoice } from "@/domain/learning/data-handling-defs";

const choices = statusValues(MEMBER_AI_CHOICE_DEFS);

type WorkspaceOptions = Pick<WorkspaceOnboarding, "workspaceName" | "aiOptions">;

// The model list alone cannot tell us whether each purpose is configured.
function availability(
	{ workspaceName, aiOptions }: WorkspaceOptions,
	choice: MemberAiChoice,
): string | undefined {
	if (choice === "NO_AI") {
		return undefined;
	}
	const option = aiOptions.find((entry) => entry.choice === choice);
	const reviews = option?.practiceReviewsReady === true;
	const questions = option?.conversationReady === true;
	if (reviews && questions) {
		return undefined;
	}
	if (reviews) {
		return `Only practice reviews are set up in ${workspaceName}.`;
	}
	if (questions) {
		return `Only questions are set up in ${workspaceName}.`;
	}
	return `Not set up in ${workspaceName} yet. You can still choose it.`;
}

interface AiChoiceFieldProps {
	saved?: MemberAiChoice;
	onChoice: (choice: MemberAiChoice) => void;
	loading?: boolean;
	disabled?: boolean;
	/** The saved choice stays checked until a new one is saved. Without it, a form keeps the draft. */
	appliesAtOnce?: boolean;
	/** The new choice is on its way. The group keeps its focus. */
	pending?: boolean;
	marker?: ReactNode;
	/** Omit in account settings. The choice applies in all workspaces. */
	workspace?: WorkspaceOptions;
}

/**
 * The one choice that a person makes about AI for their whole account, as a group of radio buttons.
 *
 * **Use it** in account settings, and in workspace setup with `workspace`, so each place asks the same question in the same words.
 * **Not for** a workspace admin's choice of models: that is in AI models. Not for another either-or setting: use `RadioGroup` in a `Field`.
 *
 * A workspace that has not set up an option says so on that card and does not disable the choice.
 * With `appliesAtOnce`, the saved choice stays checked until the new one is saved. `pending` keeps the
 * focus of the group. `loading` holds the place of the cards.
 */
export function AiChoiceField({
	saved,
	onChoice,
	loading = false,
	disabled = false,
	appliesAtOnce = false,
	pending = false,
	marker,
	workspace,
}: AiChoiceFieldProps) {
	const labelId = useId();
	const note = (
		<FieldDescription>
			{appliesAtOnce && (
				<span role="status">{pending ? "Saving…" : "Applies in all your workspaces."} </span>
			)}
			Reviews of boards and of teammates’ work use the workspace’s model. It can be a cloud model,
			and it can read your commits and comments. Hephaestus syncs your work whatever you choose.
		</FieldDescription>
	);
	return (
		<Field
			invalidTint="error"
			disabled={disabled || loading}
			className="flex min-w-0 flex-col gap-3"
		>
			<p id={labelId} className="flex items-center gap-3 text-base font-medium text-pretty">
				{marker}
				Which AI can answer your questions and review your work?
			</p>
			{appliesAtOnce && note}
			{loading ? (
				<LoadingRegion label="Loading your AI choice…">
					<div className="grid gap-2">
						{choices.map((value) => (
							<Skeleton key={value} className="h-18" />
						))}
					</div>
				</LoadingRegion>
			) : (
				// Only the member can make this choice (ADR 0170, decision 4).
				<RadioGroup
					name="ai-choice"
					aria-labelledby={labelId}
					required
					{...(appliesAtOnce
						? {
								value: saved ?? null,
								readOnly: pending,
								onValueChange: (next: MemberAiChoice, details: ChangeDetails) => {
									details.cancel();
									// An arrow key passes over choices, and each would count as the person's answer.
									if (details.reason !== "list-navigation") {
										onChoice(next);
									}
								},
							}
						: { defaultValue: saved, onValueChange: onChoice })}
					data-agent-hidden
				>
					{appliesAtOnce ? (
						<div className="divide-y border-t">
							{choices.map((value) => (
								<ChoiceRow key={value} value={value} />
							))}
						</div>
					) : (
						choices.map((value) => {
							const {
								label,
								description,
								icon: Icon,
							} = definitionFor(MEMBER_AI_CHOICE_DEFS, value);
							const limit = workspace && availability(workspace, value);
							return (
								<RadioGroupCard key={value} value={value} icon={<Icon />}>
									<span className="flex flex-wrap items-center gap-x-2 gap-y-1 font-semibold">
										{label} {saved === value && <Badge variant="secondary">Current</Badge>}
									</span>{" "}
									<span className="text-muted-foreground">{description}</span>
									{limit !== undefined && <span className="mt-1 font-medium">{limit}</span>}
								</RadioGroupCard>
							);
						})
					)}
				</RadioGroup>
			)}
			<FieldError match="valueMissing">Choose an AI option before saving.</FieldError>
			{!appliesAtOnce && note}
		</Field>
	);
}

/** One choice in the form of a setting's row: what it is on the left, its radio button at the end. */
function ChoiceRow({ value }: { value: MemberAiChoice }) {
	const { label, description, icon: Icon } = definitionFor(MEMBER_AI_CHOICE_DEFS, value);
	return (
		<label className="flex cursor-pointer items-center gap-4 py-3 text-sm">
			<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
			<span className="grid min-w-0 flex-1 gap-1 wrap-anywhere">
				<span className="font-medium">{label}</span>{" "}
				<span className="text-muted-foreground">{description}</span>
			</span>
			<RadioGroupItem value={value} />
		</label>
	);
}
