import { type ReactNode, useId } from "react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { statusValues } from "@/components/patterns/status/status-def";
import { Badge } from "@/components/ui/badge";
import { Field, FieldDescription, FieldError } from "@/components/ui/field";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";

import { MEMBER_AI_CHOICE_DEFS, type MemberAiChoice } from "./data-handling-defs";

const choices = statusValues(MEMBER_AI_CHOICE_DEFS);

type WorkspaceOptions = Pick<WorkspaceOnboarding, "workspaceName" | "aiOptions">;

// The model list alone cannot tell us whether each purpose is configured.
function availability({ workspaceName, aiOptions }: WorkspaceOptions, choice: MemberAiChoice) {
	if (choice === "NO_AI") {
		return;
	}
	const option = aiOptions.find((entry) => entry.choice === choice);
	if (!option?.practiceReviewsReady && !option?.conversationReady) {
		return `Not set up in ${workspaceName} yet. You can still choose this option.`;
	}
	if (!option.practiceReviewsReady) {
		return `Only questions are set up in ${workspaceName}.`;
	}
	if (!option.conversationReady) {
		return `Only practice reviews are set up in ${workspaceName}.`;
	}
}

interface AiChoiceFieldProps {
	saved?: MemberAiChoice;
	onChoice: (choice: MemberAiChoice) => void;
	loading?: boolean;
	disabled?: boolean;
	marker?: ReactNode;
	/** Omit in account settings. The choice applies in all workspaces. */
	workspace?: WorkspaceOptions;
}

/** One account-wide decision. Workspace availability explains local limits without disabling a choice. */
export function AiChoiceField({ saved, onChoice, loading, disabled, marker, workspace }: AiChoiceFieldProps) {
	const labelId = useId();
	return (
		<Field invalidTint="error" disabled={disabled || loading} className="flex min-w-0 flex-col gap-3">
			<p id={labelId} className="flex items-center gap-3 text-base leading-snug font-medium text-pretty">
				{marker}
				Which AI can answer your questions and review your work?
			</p>
			{loading ? (
				<div className="grid gap-2" aria-busy="true">
					<span className="sr-only">Loading your AI choice…</span>
					{choices.map((value) => <Skeleton key={value} className="h-18" />)}
				</div>
			) : (
				// Only the member can make this choice (ADR 0170, decision 4).
				<RadioGroup name="ai-choice" aria-labelledby={labelId} required defaultValue={saved}
					onValueChange={onChoice} data-agent-hidden>
					{choices.map((value) => {
						const { label, description, icon: Icon } = MEMBER_AI_CHOICE_DEFS[value];
						const note = workspace && availability(workspace, value);
						return (
							<RadioGroupCard key={value} value={value}
								className="grid-cols-[auto_minmax(0,1fr)] items-start gap-x-3 px-4 py-3 pe-11">
								<Icon aria-hidden className="mt-0.5 size-4 text-muted-foreground" />
								<span className="grid min-w-0 gap-0.5 wrap-anywhere">
									<span className="flex flex-wrap items-center gap-x-2 gap-y-1 leading-5 font-semibold">
										{label} {saved === value && <Badge variant="secondary">Current</Badge>}
									</span>
									<span className="text-muted-foreground">{description}</span>
									{note && <span className="mt-1 font-medium">{note}</span>}
								</span>
							</RadioGroupCard>
						);
					})}
				</RadioGroup>
			)}
			<FieldError match="valueMissing">Choose an AI option before saving.</FieldError>
			<FieldDescription>
				Reviews of team projects and teammates’ work use the workspace’s model. Even with In-house,
				those reviews can send your commits or comments to a cloud provider.
				Your choice does not change what Hephaestus syncs or stores.
			</FieldDescription>
		</Field>
	);
}
