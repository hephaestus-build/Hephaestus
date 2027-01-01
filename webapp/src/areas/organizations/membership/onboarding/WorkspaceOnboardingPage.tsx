import { CheckIcon, Link2Icon, SparklesIcon } from "lucide-react";
import { type SubmitEvent, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { focusOnArrival } from "@/lib/focus-on-arrival";
import { isVisibleReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

import type { WorkspaceAiModel, WorkspaceOnboarding } from "@/api/types.gen";
import {
	linkAvailable,
	onboardingNames,
	openRequiredLinks,
} from "@/areas/organizations/workspaces/lib/onboarding-links";
import { AI_CONNECTION_PLATFORM_META } from "@/components/icons/ai-connection-platform-logos";
import { AI_MODEL_BRAND_META } from "@/components/icons/ai-model-brand-logos";
import { AiMark } from "@/components/icons/AiMark";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { StepMarker } from "@/components/patterns/page/StepMarker";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	type MemberAiChoice,
	memberAiChoiceTitle,
} from "@/components/practice-vocabulary/data-handling-defs";
import { DataHandlingBadge } from "@/components/practice-vocabulary/DataHandlingBadge";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";

import { AiChoiceField } from "@/components/practice-vocabulary/AiChoiceField";

export type OnboardingAction = "save" | "continue";
export type OnboardingSubmission =
	| { status: "idle" }
	| { status: "saving"; action: OnboardingAction }
	| { status: "error"; action: OnboardingAction; message: string };

export interface WorkspaceOnboardingPageProps {
	/** `?step=accounts` after an OAuth round-trip: resume at the accounts section when it loads. */
	focus?: "accounts";
	state:
		| { status: "loading" }
		| {
				status: "error";
				error: unknown;
				pending: boolean;
				onRetry: () => void;
				/** Plain navigation: with nothing loaded there is nothing to record. */
				onLeave: () => void;
		  }
		| {
				status: "ready";
				data: WorkspaceOnboarding;
				submission: OnboardingSubmission;
				/** A background refetch that failed. A pending refetch shows nothing (the < 1 s rule). */
				refresh?: { status: "error"; error: unknown; pending: boolean; onRetry: () => void };
				/** Saves `choice` if it differs from `data.aiChoice`; on a first visit then finishes setup and leaves. */
				onSubmit: (choice: MemberAiChoice) => void;
				/** Persists `draft` before the OAuth redirect so the round-trip never loses an answer. */
				onLink: (registrationId: string, draft: MemberAiChoice | undefined) => void;
				/** First visit: dismiss (records the setup as seen) then leave. Return visit: plain navigation, no write. */
				onLeave: () => void;
		  };
}

function joinNames(names: readonly string[]): string {
	return names.join(" and ");
}

export function WorkspaceOnboardingPage({ focus, state }: WorkspaceOnboardingPageProps) {
	const [draft, setDraft] = useState<{
		choice: MemberAiChoice;
		initialChoice: MemberAiChoice | undefined;
	}>();
	const id = useId();

	const ready = state.status === "ready" ? state : undefined;
	const data = ready?.data;
	const saved = data?.aiChoice;
	// A refetch can replace the group until the member starts a draft.
	const initialChoice = draft ? draft.initialChoice : saved;
	const { firstVisit, answered, choice, changed, links, canSubmit, heading, intro, hint, models } =
		memberSetupState(data, draft?.choice, focus);
	const submission: OnboardingSubmission = ready?.submission ?? { status: "idle" };
	const saving = submission.status === "saving";
	const savingAction = submission.status === "saving" ? submission.action : undefined;

	let saveLabel = "Save AI choice";
	if (savingAction === "save") {
		saveLabel = "Saving…";
	}
	let leaveLabel = firstVisit ? "Skip for now" : "Back to workspace";
	if (savingAction === "continue") {
		leaveLabel = "Skipping…";
	}

	const accountsRequired = links.some((link) => link.required && linkAvailable(link));
	const linkName = onboardingNames(links);

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (ready === undefined || choice === undefined || !canSubmit || saving) {
			return;
		}
		ready.onSubmit(choice);
	}

	return (
		<div className="bg-background">
			<form onSubmit={submit}>
				<PageLayout width="focused">
					<PageHeader title={heading} description={intro} />

					<Separator />

					{state.status === "loading" && (
						<LoadingRegion label="Loading your setup…">
							<div className="space-y-3">
								<Skeleton className="h-6 w-2/3" />
								<Skeleton className="h-18" />
								<Skeleton className="h-18" />
								<Skeleton className="h-18" />
							</div>
						</LoadingRegion>
					)}
					{state.status === "error" && (
						<QueryErrorAlert
							error={state.error}
							title="We could not load your setup"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					)}
					{state.status === "ready" && (
						<>
							<AiChoiceField
								key={initialChoice}
								saved={saved}
								disabled={saving}
								marker={<StepMarker icon={SparklesIcon} done={answered} />}
								workspace={state.data}
								onChoice={(nextChoice) => setDraft({ choice: nextChoice, initialChoice })}
							/>
							{choice !== undefined && choice !== "NO_AI" && models.length > 0 && (
								<WorkspaceModels workspaceName={state.data.workspaceName} models={models} />
							)}

							{links.length > 0 && (
								<>
									<Separator />

									<Section
										ref={focus === "accounts" ? focusOnArrival : undefined}
										tabIndex={-1}
										className="focus-visible:outline-hidden"
										id={`${id}-accounts`}
										title={
											<span className="flex items-start gap-3">
												<StepMarker
													icon={Link2Icon}
													done={links.every(
														(link) => isVisibleReference(link.reference) && link.linked,
													)}
												/>
												<span className="min-w-0">Connect your accounts</span>
											</span>
										}
										description={
											accountsRequired
												? "You can save your AI choice before connecting required accounts."
												: "Optional. You can do this later in your settings."
										}
									>
										<ItemGroup variant="outline">
											<ItemScope items={links.map((link) => link.reference)}>
												{links.map((link) => {
													const available = linkAvailable(link);
													const visible = isVisibleReference(link.reference);
													const team =
														visible && hasText(link.teamName) ? ` for ${link.teamName}` : "";
													const rowDescription =
														!available && (!visible || !link.linked)
															? `Unavailable right now${team}. You can continue without it.`
															: `${link.required ? "Required" : "Optional"}${team}`;
													const descriptionId = `${id}-link-${link.connectionId}`;
													return (
														<Item key={link.connectionId} variant="row" role="listitem">
															<ItemContent>
																<ItemTitle className="break-words">
																	{visible ? (
																		<ItemReference
																			to={link.reference}
																			level="named"
																			interactive={false}
																		/>
																	) : (
																		linkName(link)
																	)}
																</ItemTitle>

																<ItemDescription id={descriptionId}>
																	{rowDescription}
																</ItemDescription>
															</ItemContent>
															{visible && (
																<ItemActions>
																	{link.linked ? (
																		<Badge variant="secondary">
																			<CheckIcon aria-hidden="true" /> Connected
																		</Badge>
																	) : (
																		<Button
																			type="button"
																			variant="outline"
																			disabled={
																				!available || !hasText(link.registrationId) || saving
																			}
																			aria-describedby={descriptionId}
																			aria-label={`${changed ? "Save and connect" : "Connect"} ${linkName(link)}`}
																			onClick={() => {
																				if (available && hasText(link.registrationId)) {
																					state.onLink(link.registrationId, draft?.choice);
																				}
																			}}
																		>
																			{changed ? "Save and connect" : "Connect"}
																		</Button>
																	)}
																</ItemActions>
															)}
														</Item>
													);
												})}
											</ItemScope>
										</ItemGroup>
									</Section>
								</>
							)}
						</>
					)}

					{ready?.refresh?.status === "error" && (
						<QueryErrorAlert
							error={ready.refresh.error}
							title="We could not refresh your setup"
							pending={ready.refresh.pending}
							onRetry={ready.refresh.onRetry}
						/>
					)}
					<AlertRegion priority="assertive">
						{submission.status === "error" && (
							<Alert variant="destructive">
								<AlertTitle>
									{submission.action === "save"
										? "We could not save your AI choice"
										: "We could not continue to your workspace"}
								</AlertTitle>
								<AlertDescription>{submission.message}</AlertDescription>
							</Alert>
						)}
					</AlertRegion>

					{state.status !== "loading" && (
						<>
							<Separator />

							<footer className="flex flex-col gap-4 sm:flex-row-reverse sm:items-center sm:justify-between">
								<div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-4">
									<p
										aria-live="polite"
										id={`${id}-hint`}
										className="text-sm text-muted-foreground empty:hidden"
									>
										{hint}
									</p>
									{ready !== undefined && (
										<Button
											pending={savingAction === "save"}
											type="submit"
											disabled={saving || !canSubmit}
											aria-describedby={hasText(hint) ? `${id}-hint` : undefined}
											data-agent-hidden
										>
											{saveLabel}
										</Button>
									)}
								</div>
								<Button
									pending={savingAction === "continue"}
									type="button"
									aria-describedby={firstVisit ? `${id}-skip-hint` : undefined}
									variant="ghost"
									disabled={saving}
									onClick={state.onLeave}
									className="self-start text-muted-foreground sm:-ml-3"
								>
									{leaveLabel}
								</Button>
							</footer>
							{firstVisit && (
								<p id={`${id}-skip-hint`} className="text-sm text-muted-foreground">
									Skipping discards unsaved changes. {skipHint(data)}
								</p>
							)}
						</>
					)}

					<LegalLinks />
				</PageLayout>
			</form>
		</div>
	);
}

function skipHint(data: WorkspaceOnboarding | undefined): string {
	if (data?.aiChoice != null) {
		return `Your saved choice (${memberAiChoiceTitle(data.aiChoice)}) stays in effect.`;
	}
	return "Without a choice, Hephaestus cannot answer your questions. Practice reviews still use the workspace’s model.";
}

function memberSetupState(
	data: WorkspaceOnboarding | undefined,
	draft: MemberAiChoice | undefined,
	focus: WorkspaceOnboardingPageProps["focus"],
) {
	const firstVisit = data?.needsSetup === true;
	const afterLink = focus === "accounts" && data !== undefined && !firstVisit;
	const answered = data?.aiChoice != null;
	const choice = draft ?? data?.aiChoice;
	const changed = choice !== data?.aiChoice;
	const links = data?.links ?? [];
	const openRequired = openRequiredLinks(links);
	const openRequiredNames = joinNames(openRequired.map(onboardingNames(links)));
	const requiredSatisfied = openRequired.length === 0;
	const canSubmit =
		choice === undefined ? firstVisit : changed || (firstVisit && requiredSatisfied);
	const heading = "Your AI choice";
	const models = data?.aiOptions.find((option) => option.choice === choice)?.models ?? [];
	let intro: string | undefined;
	let hint: string | undefined;
	if (data !== undefined) {
		const about = "Your choice applies to all your workspaces.";
		intro = firstVisit ? `Set up Hephaestus for ${data.workspaceName}. ${about}` : about;
		if (choice === undefined) {
			hint = firstVisit ? "Choose an answer to continue." : "Choose an answer, then save.";
		} else if (firstVisit && !requiredSatisfied) {
			hint = changed
				? `Save your AI choice now. Connect ${openRequiredNames} to finish setup.`
				: `Connect ${openRequiredNames} to finish setup.`;
		} else if (!firstVisit && changed) {
			hint = "Changes apply to future requests. Requests already sent cannot be recalled.";
		} else if (afterLink) {
			hint = "You can return to your workspace.";
		} else if (!firstVisit) {
			hint = `Current choice: ${memberAiChoiceTitle(choice)}`;
		}
	}

	return {
		firstVisit,
		answered,
		choice,
		changed,
		links,
		canSubmit,
		heading,
		intro,
		hint,
		models,
	};
}

function WorkspaceModels({
	workspaceName,
	models,
}: {
	workspaceName: string;
	models: readonly WorkspaceAiModel[];
}) {
	const headingId = useId();
	return (
		<section aria-labelledby={headingId} className="space-y-2">
			<h2 id={headingId} className="text-sm font-medium text-foreground">
				Models in {workspaceName}
			</h2>
			<ItemGroup variant="outline">
				{models.map((model) => {
					const detail = [
						model.brand ? AI_MODEL_BRAND_META[model.brand].label : undefined,
						model.connectionPlatform
							? `through ${AI_CONNECTION_PLATFORM_META[model.connectionPlatform].label}`
							: undefined,
					].filter((part) => part !== undefined);
					return (
						<Item
							key={`${model.name}-${model.brand ?? "unknown"}-${model.connectionPlatform ?? "unknown"}`}
							variant="row"
							size="sm"
							role="listitem"
						>
							<ItemMedia>
								<AiMark brand={model.brand} platform={model.connectionPlatform} />
							</ItemMedia>
							<ItemContent>
								<ItemTitle className="break-words">{model.name}</ItemTitle>
								{detail.length > 0 && <ItemDescription>{detail.join(" · ")}</ItemDescription>}
							</ItemContent>
							<ItemActions>
								<DataHandlingBadge tier={model.dataHandlingTier} />
							</ItemActions>
						</Item>
					);
				})}
			</ItemGroup>
			<p className="text-xs text-muted-foreground">Workspace admins specify who runs each model.</p>
		</section>
	);
}
