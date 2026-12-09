import { Field, FieldDescription, FieldError } from "@ui-sdk/react/field";
import { CheckIcon, InfoIcon, Link2Icon, SparklesIcon } from "lucide-react";
import { type SubmitEvent, useEffect, useId, useRef, useState } from "react";
import { hasText } from "@/lib/text";

import type {
	WorkspaceAiModel,
	WorkspaceOnboarding,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { LegalLinks } from "@/components/auth/LegalLinks";
import { StepMarker } from "@/components/auth/StepMarker";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { HephaestusSays } from "@/components/conversation/HephaestusSays";
import { AI_CONNECTION_PLATFORM_META } from "@/components/icons/ai-connection-platform-logos";
import { AI_MODEL_BRAND_META } from "@/components/icons/ai-model-brand-logos";
import { AiMark } from "@/components/icons/AiMark";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import {
	type MemberAiChoice,
	memberAiChoiceTitle,
} from "@/components/practice-vocabulary/data-handling-defs";
import { DataHandlingBadge } from "@/components/practice-vocabulary/DataHandlingBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
import { openRequiredLinks } from "@/lib/onboarding-links";
import { type WorkspaceCoverage, workspaceCoverage } from "@/lib/workspace-coverage";

import { AiChoiceCards } from "./AiChoiceCards";

export type OnboardingAction = "save" | "continue";
export type OnboardingSubmission =
	| { status: "idle" }
	| { status: "saving"; action: OnboardingAction }
	| { status: "error"; action: OnboardingAction; message: string };

export interface WorkspaceOnboardingPageProps {
	/** `?step=accounts` after an OAuth round-trip: focus lands on the accounts Section, not the h1. */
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
	const accountsRef = useRef<HTMLElement>(null);
	const alertRef = useRef<HTMLDivElement>(null);

	const ready = state.status === "ready" ? state : undefined;
	const data = ready?.data;
	const saved = data?.aiChoice;
	// A refetch can replace the group until the member starts a draft.
	const initialChoice = draft ? draft.initialChoice : saved;
	const {
		firstVisit,
		afterLink,
		answered,
		choice,
		changed,
		links,
		openRequiredNames,
		requiredSatisfied,
		canSubmit,
		coverage,
		conversationSetUp,
		heading,
		intro,
		hint,
		models,
	} = memberSetupState(data, draft?.choice, focus);
	const submission: OnboardingSubmission = ready?.submission ?? { status: "idle" };
	const saving = submission.status === "saving";
	const savingAction = submission.status === "saving" ? submission.action : undefined;
	const submissionStatus = submission.status;
	const accountsMounted = links.length > 0;

	// The Section is not in the DOM until setup has loaded, so this waits for it rather than for
	// mount: after an OAuth round-trip the page is a fresh document and loads before it renders.
	useEffect(() => {
		if (focus === "accounts" && accountsMounted) {
			accountsRef.current?.focus();
		}
	}, [focus, accountsMounted]);

	useEffect(() => {
		if (submissionStatus === "error") {
			alertRef.current?.focus();
		}
	}, [submissionStatus]);

	const narration = onboardingNarration({
		status: state.status,
		changed,
		firstVisit,
		answered,
		requiredSatisfied,
		choice,
		coverage: coverage?.level ?? "covered",
		openRequiredNames,
		afterLink,
	});

	let saveLabel = "Save AI choice";
	if (savingAction === "save") {
		saveLabel = "Saving…";
	}
	let leaveLabel = firstVisit ? "Skip for now" : "Back to workspace";
	if (savingAction === "continue") {
		leaveLabel = "Skipping…";
	}

	const accountsRequired = links.some((link) => link.required && link.available);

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
				<PageLayout className="max-w-4xl px-6 py-10">
					<header className="space-y-4">
						<h1 className="text-2xl font-semibold tracking-tight break-words">{heading}</h1>
						{/* Hephaestus speaks only where a conversation model is ready; until that is known, the page does. */}
						{conversationSetUp ? (
							<HephaestusSays intro={intro} narration={narration} />
						) : (
							<div>
								<p>{intro}</p>
								<p aria-live="polite" className="mt-2 font-medium">
									{narration}
								</p>
							</div>
						)}
					</header>

					<Separator />

					{state.status === "loading" && (
						<div className="space-y-6" aria-busy="true">
							<span className="sr-only">Loading…</span>
							<Skeleton className="h-20 w-full" />
							<div className="grid gap-3 md:grid-cols-3">
								<Skeleton className="h-64" />
								<Skeleton className="h-64" />
								<Skeleton className="h-64" />
							</div>
						</div>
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
							<Field disabled={saving} className="flex min-w-0 flex-col gap-4">
								<div>
									<p
										id={`${id}-ai-choice`}
										className="flex items-center gap-3 text-base leading-snug font-medium text-pretty"
									>
										<StepMarker icon={SparklesIcon} done={answered} />
										<span>Which AI may handle your work?</span>
									</p>
									<FieldDescription className="text-sm text-pretty text-muted-foreground">
										{conversationSetUp
											? "Hephaestus reviews your work against your team’s practices and talks it through with you."
											: "Hephaestus can review your work against your team’s practices where set up."}{" "}
										Choose which AI may do that. Cloud also allows in-house models. What Hephaestus
										syncs and stores does not change.
									</FieldDescription>
								</div>
								<AiChoiceCards
									key={initialChoice}
									labelledBy={`${id}-ai-choice`}
									saved={saved}
									onChoice={(nextChoice) => setDraft({ choice: nextChoice, initialChoice })}
									workspace={{
										name: state.data.workspaceName,
										models: Object.fromEntries(
											state.data.aiOptions.map((option) => [option.choice, option.models]),
										),
										conversationSetUp,
									}}
								/>
								<FieldError match="valueMissing" className="text-sm text-destructive">
									Choose an AI option before saving.
								</FieldError>
								{choice !== undefined && models.length > 0 && (
									<WorkspaceModels
										workspaceName={state.data.workspaceName}
										choice={choice}
										models={models}
									/>
								)}
								{hasText(coverage?.sentence) && (
									<p className="flex items-start gap-2 text-sm text-muted-foreground">
										<InfoIcon
											className="mt-0.5 size-4 shrink-0 text-highlight"
											aria-hidden="true"
										/>
										{coverage.sentence}
									</p>
								)}
							</Field>

							{links.length > 0 && (
								<>
									<Separator />

									<Section
										ref={accountsRef}
										tabIndex={-1}
										className="focus-visible:outline-hidden"
										id={`${id}-accounts`}
										title={
											<span className="flex items-start gap-3">
												<StepMarker icon={Link2Icon} done={links.every((link) => link.linked)} />
												<span className="min-w-0">Connect your accounts</span>
											</span>
										}
										description={
											accountsRequired
												? "Connect the accounts marked Required to finish setup. Your AI choice can be saved without connecting them."
												: "Optional. You can do this later from User settings."
										}
									>
										<ItemGroup>
											{links.map((link) => {
												const Icon = getProviderIcon(link.providerType);
												const team = hasText(link.teamName) ? ` for ${link.teamName}` : "";
												const rowDescription =
													!link.available && !link.linked
														? `Unavailable right now${team}. You can continue without it.`
														: `${link.required ? "Required" : "Optional"}${team}`;
												const descriptionId = `${id}-link-${link.connectionId}`;
												return (
													<Item key={link.connectionId} variant="outline" role="listitem">
														<ItemMedia variant="icon">
															<Icon />
														</ItemMedia>
														<ItemContent>
															<ItemTitle className="break-words">{link.displayName}</ItemTitle>

															<ItemDescription id={descriptionId} className="line-clamp-none">
																{rowDescription}
															</ItemDescription>
														</ItemContent>
														<ItemActions className="w-full justify-end sm:w-auto">
															{link.linked ? (
																<Badge variant="secondary">
																	<CheckIcon aria-hidden="true" /> Connected
																</Badge>
															) : (
																<Button
																	type="button"
																	variant="outline"
																	disabled={
																		!link.available || !hasText(link.registrationId) || saving
																	}
																	aria-describedby={descriptionId}
																	aria-label={`${changed ? "Save and connect" : "Connect"} ${link.displayName}`}
																	onClick={() => {
																		if (hasText(link.registrationId)) {
																			state.onLink(link.registrationId, draft?.choice);
																		}
																	}}
																>
																	{changed ? "Save and connect" : "Connect"}
																</Button>
															)}
														</ItemActions>
													</Item>
												);
											})}
										</ItemGroup>
									</Section>
								</>
							)}
						</>
					)}

					{/* Each alert announces itself on insertion through its role, so nothing else is live;
					    the focus move that follows a failed write reads it again for anyone who missed it. */}
					{ready?.refresh?.status === "error" && (
						<QueryErrorAlert
							error={ready.refresh.error}
							title="We could not refresh your setup"
							pending={ready.refresh.pending}
							onRetry={ready.refresh.onRetry}
						/>
					)}
					{submission.status === "error" && (
						<Alert ref={alertRef} tabIndex={-1} variant="destructive">
							<AlertTitle>
								{submission.action === "save"
									? "We could not save your AI choice"
									: "We could not continue to your workspace"}
							</AlertTitle>
							<AlertDescription>{submission.message}</AlertDescription>
						</Alert>
					)}

					{state.status !== "loading" && (
						<>
							<Separator />

							<footer className="flex flex-col gap-4 sm:flex-row-reverse sm:items-center sm:justify-between">
								<div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-4">
									{hasText(hint) && (
										<p id={`${id}-hint`} className="text-sm text-muted-foreground">
											{hint}
										</p>
									)}
									{ready !== undefined && (
										<Button
											pending={savingAction === "save"}
											type="submit"
											disabled={saving || !canSubmit}
											aria-describedby={hasText(hint) ? `${id}-hint` : undefined}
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
									Skipping does not save an answer selected above. {skipHint(data)}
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
	return data?.aiChoiceRequired === true
		? "This workspace cannot use AI for you until you save an answer."
		: "Without an answer, a workspace that does not require one may use a model that does not say how it handles data.";
}

function onboardingNarration({
	status,
	changed,
	firstVisit,
	answered,
	requiredSatisfied,
	choice,
	coverage,
	openRequiredNames,
	afterLink,
}: {
	status: WorkspaceOnboardingPageProps["state"]["status"];
	changed: boolean;
	firstVisit: boolean;
	answered: boolean;
	requiredSatisfied: boolean;
	choice: MemberAiChoice | undefined;
	coverage: WorkspaceCoverage["level"];
	openRequiredNames: string;
	/** A return visit reached through an OAuth round-trip: nothing is owed, the exit is the ghost button. */
	afterLink: boolean;
}): string {
	if (status === "loading") {
		return "Loading your setup…";
	}
	if (status === "error") {
		return "Your setup did not load.";
	}
	if (changed) {
		const uncovered =
			coverage === "none" ? "That is not set up here yet. Nothing switches you elsewhere. " : "";
		if (firstVisit) {
			return requiredSatisfied
				? `${uncovered}Select Save AI choice to apply your choice in every workspace.`
				: `${uncovered}Save your AI choice now. You can connect your accounts separately.`;
		}
		return `${uncovered}Save to apply your new choice in every workspace. Requests already sent cannot be recalled.`;
	}
	if (choice === undefined) {
		return "Compare the three below. Any answer is fine, including none.";
	}
	if (coverage === "none") {
		return "Your choice is not set up here yet. Nothing switches you anywhere else.";
	}
	if (coverage === "partial") {
		return "Part of your choice is not set up here yet. Nothing switches you anywhere else.";
	}
	if (firstVisit && answered) {
		return requiredSatisfied
			? "Your AI choice is set and holds in all your workspaces. Let’s get to work."
			: `Your AI choice is set and holds in all your workspaces. Connect ${openRequiredNames} and you’re in.`;
	}
	if (firstVisit) {
		return requiredSatisfied
			? "That’s everything. Let’s get to work."
			: `Noted. Connect ${openRequiredNames} and you’re in.`;
	}
	if (afterLink) {
		return "Your accounts are connected. Head back to your workspace whenever you’re ready.";
	}
	return `You chose ${memberAiChoiceTitle(choice)}. Change it whenever you like.`;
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
	const coverage =
		data !== undefined && choice !== undefined ? workspaceCoverage(data, choice) : undefined;
	const links = data?.links ?? [];
	const openRequired = openRequiredLinks(links);
	const openRequiredNames = joinNames(openRequired.map((link) => link.displayName));
	const requiredSatisfied = openRequired.length === 0;
	const canSubmit =
		choice === undefined ? firstVisit : changed || (firstVisit && requiredSatisfied);
	const heading = "Your AI choice";
	const models = data?.aiOptions.find((option) => option.choice === choice)?.models ?? [];
	const workspaceName = data?.workspaceName ?? "this workspace";
	// Whether any choice would bring Hephaestus here, so the question names it.
	const conversationSetUp = data?.aiOptions.some((option) => option.conversationReady) === true;
	let intro = "Your answer controls future AI requests across all your workspaces.";
	if (firstVisit) {
		intro = conversationSetUp
			? `Before you start in ${workspaceName}, one question. Your answer controls future AI requests for practice reviews and conversations across all your workspaces.`
			: `Before you start in ${workspaceName}, one question. ${intro}`;
	} else if (conversationSetUp) {
		intro = `Your answer controls future AI requests for practice reviews and conversations in ${workspaceName}, and holds in all your workspaces.`;
	}
	let hint: string | undefined;
	if (data !== undefined) {
		if (choice === undefined) {
			hint = firstVisit ? "Choose an answer to continue." : "Choose an answer, then save.";
		} else if (firstVisit && !requiredSatisfied) {
			hint = changed
				? `Save your AI choice now. Connect ${openRequiredNames} to finish setup.`
				: `Connect ${openRequiredNames} to finish setup.`;
		} else if (!firstVisit && !changed) {
			hint = "Applies in all your workspaces. You can change your answer at any time.";
		}
	}

	return {
		firstVisit,
		afterLink,
		answered,
		choice,
		changed,
		links,
		openRequiredNames,
		requiredSatisfied,
		canSubmit,
		coverage,
		conversationSetUp,
		heading,
		intro,
		hint,
		models,
	};
}

function WorkspaceModels({
	workspaceName,
	choice,
	models,
}: {
	workspaceName: string;
	choice: MemberAiChoice;
	models: readonly WorkspaceAiModel[];
}) {
	const headingId = useId();
	return (
		<section aria-labelledby={headingId} className="space-y-2">
			<h2 id={headingId} className="text-sm font-medium text-foreground">
				{memberAiChoiceTitle(choice)} models in {workspaceName}
			</h2>
			<ItemGroup className="grid gap-2 sm:grid-cols-2">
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
							variant="outline"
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
			<p className="text-xs text-muted-foreground">
				Your admins declare whether each model is in-house or cloud. The icons show who made a model
				and which service runs it. They do not decide where your work goes.
			</p>
		</section>
	);
}
