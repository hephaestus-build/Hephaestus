import { UserRoundCog } from "lucide-react";
import { useState, type ReactNode } from "react";

import { InlineLink } from "@/components/common/InlineLink";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Button } from "@/components/ui/button";
import { Separator } from "@/components/ui/separator";

import { AiChoiceSection, type AiChoiceSectionProps } from "./AiChoiceSection";
import {
	BrowserAssistantSection,
	type BrowserAssistantSectionProps,
} from "./BrowserAssistantSection";
import { DangerZoneSection, type DangerZoneSectionProps } from "./DangerZoneSection";
import {
	EmailPreferencesSection,
	hasEmailPreferences,
	type EmailPreferencesSectionProps,
} from "./EmailPreferencesSection";
import { HostGrantsSection, type HostGrantsSectionProps } from "./HostGrantsSection";
import { LeaveWorkspaceSection, type LeaveWorkspaceSectionProps } from "./LeaveWorkspaceSection";
import { LinkedAccountsSection, type LinkedAccountsSectionProps } from "./LinkedAccountsSection";
import {
	OperatorStatementSection,
	type OperatorStatementSectionProps,
} from "./OperatorStatementSection";
import {
	PracticeFeedbackSection,
	type PracticeFeedbackSectionProps,
} from "./PracticeFeedbackSection";
import {
	hasProductFeedbackSharing,
	ProductFeedbackSharingSection,
	type ProductFeedbackSharingSectionProps,
} from "./ProductFeedbackSharingSection";
import { PublicActivitySection, type PublicActivitySectionProps } from "./PublicActivitySection";
import {
	ResearchParticipationSection,
	type ResearchParticipationSectionProps,
} from "./ResearchParticipationSection";
import { SessionsSection, type SessionsSectionProps } from "./SessionsSection";
import {
	SlackPreferencesSection,
	type SlackPreferencesSectionProps,
} from "./SlackPreferencesSection";
import { SupportSharesSection, type SupportSharesSectionProps } from "./SupportSharesSection";
import {
	hasWeeklyDigest,
	WeeklyDigestSection,
	type WeeklyDigestSectionProps,
} from "./WeeklyDigestSection";

export interface SettingsPageProps {
	passkeys?: ReactNode;
	emailPreferencesProps: EmailPreferencesSectionProps;
	weeklyDigestProps: WeeklyDigestSectionProps;
	practiceFeedbackProps: PracticeFeedbackSectionProps;
	researchProps: ResearchParticipationSectionProps;
	showResearchSection: boolean;
	aiChoiceProps: AiChoiceSectionProps;
	/** Absent, the Browser assistant setting is not shown: the route decides when it applies. */
	browserAssistantProps?: BrowserAssistantSectionProps;
	publicActivityProps: PublicActivitySectionProps;
	/** Absent, or with no public repository on the instance, the section is not shown. */
	productFeedbackSharingProps?: ProductFeedbackSharingSectionProps;
	linkedAccountsProps: LinkedAccountsSectionProps;
	slackPreferencesProps: SlackPreferencesSectionProps;
	showSlackPreferencesSection?: boolean;
	sessionsProps: SessionsSectionProps;
	hostGrantsProps: HostGrantsSectionProps;
	leaveWorkspaceProps: LeaveWorkspaceSectionProps;
	supportSharesProps: SupportSharesSectionProps;
	operatorStatementProps: OperatorStatementSectionProps;
	dangerZoneProps: DangerZoneSectionProps;
	loading?: boolean;
	settingsError?: boolean;
	onRetrySettings?: () => void;
}

export function SettingsPage({
	passkeys,
	emailPreferencesProps,
	weeklyDigestProps,
	practiceFeedbackProps,
	researchProps,
	showResearchSection,
	aiChoiceProps,
	browserAssistantProps,
	publicActivityProps,
	productFeedbackSharingProps,
	linkedAccountsProps,
	slackPreferencesProps,
	showSlackPreferencesSection = true,
	sessionsProps,
	hostGrantsProps,
	leaveWorkspaceProps,
	supportSharesProps,
	operatorStatementProps,
	dangerZoneProps,
	loading = false,
	settingsError = false,
	onRetrySettings,
}: SettingsPageProps) {
	const { isLoading: practiceFeedbackLoading = false, ...practiceFeedbackRest } =
		practiceFeedbackProps;
	const { isLoading: researchLoading = false, ...researchRest } = researchProps;
	const { loading: aiChoiceLoading = false, ...aiChoiceRest } = aiChoiceProps;
	const { loading: linkedLoading = false, ...linkedRest } = linkedAccountsProps;
	const { loading: slackLoading = false, ...slackRest } = slackPreferencesProps;

	const practiceFeedbackPending = loading || practiceFeedbackLoading;

	// Once shown with its switch, the weekly digest stays for this visit: turning it off where none
	// is written would otherwise remove the switch the reader just used.
	const digestState = weeklyDigestProps.state;
	const [keepWeeklyDigest, setKeepWeeklyDigest] = useState(false);
	if (digestState.status === "ready" && hasWeeklyDigest(digestState) && !keepWeeklyDigest) {
		setKeepWeeklyDigest(true);
	}
	const showWeeklyDigest = keepWeeklyDigest || hasWeeklyDigest(digestState);

	const destinations = [
		{ id: "connected-accounts", label: "Connected accounts" },
		...(passkeys === undefined ? [] : [{ id: "passkeys", label: "Passkeys" }]),
		{ id: "preferences", label: "Preferences" },
		...(showResearchSection ? [{ id: "research", label: "Research participation" }] : []),
		{ id: "workspaces", label: "Workspaces" },
		{ id: "support-shares", label: "Support shares" },
		{ id: "operator", label: "Who runs this server" },
		{ id: "danger-zone", label: "Danger zone" },
	];

	return (
		<PageLayout>
			<PageHeader
				icon={<UserRoundCog />}
				title="User settings"
				description="Manage your preferences, connected accounts, passkeys, and sessions."
			/>

			<div className="max-w-3xl space-y-8">
				{/* Links to the groups below, named as they render: a section that is not shown is not listed. */}
				<nav aria-label="Settings sections">
					<ul className="flex flex-wrap gap-x-4 gap-y-2 text-sm">
						{destinations.map(({ id, label }) => (
							<li key={id}>
								<InlineLink href={`#${id}`}>{label}</InlineLink>
							</li>
						))}
					</ul>
				</nav>

				{/* The account group, under the link to its first heading: how you sign in, your passkeys,
				    where you are signed in, and the editors that act for your team projects. */}
				<Separator />
				<div id="connected-accounts" className="scroll-mt-20 space-y-8">
					<LinkedAccountsSection {...linkedRest} loading={linkedLoading} />
					{passkeys !== undefined && (
						<>
							<Separator />
							<div id="passkeys" className="scroll-mt-20">
								{passkeys}
							</div>
						</>
					)}
					<Separator />
					<SessionsSection {...sessionsProps} />
					<Separator />
					<div id="connected-editors" className="scroll-mt-20">
						<HostGrantsSection {...hostGrantsProps} />
					</div>
				</div>

				<Separator />
				<div id="preferences" className="scroll-mt-20 space-y-8">
					{/* Only the setting the preferences read holds waits on it; every other section has its own read. */}
					{settingsError ? (
						<section className="space-y-2" aria-labelledby="settings-error-heading">
							<h2 id="settings-error-heading" className="text-xl font-semibold">
								Preferences
							</h2>
							<p className="text-sm text-destructive" role="alert">
								We could not load your preferences, so your practice feedback setting is not shown.
							</p>
							{onRetrySettings && (
								<Button variant="outline" size="sm" onClick={onRetrySettings}>
									Retry
								</Button>
							)}
						</section>
					) : (
						<PracticeFeedbackSection
							{...practiceFeedbackRest}
							isLoading={practiceFeedbackPending}
						/>
					)}

					<Separator />
					<div id="ai-choice" className="scroll-mt-20">
						<AiChoiceSection {...aiChoiceRest} loading={aiChoiceLoading} />
					</div>

					{browserAssistantProps !== undefined && (
						<>
							<Separator />
							<BrowserAssistantSection {...browserAssistantProps} />
						</>
					)}

					<Separator />
					<PublicActivitySection {...publicActivityProps} />

					{productFeedbackSharingProps !== undefined &&
						hasProductFeedbackSharing(productFeedbackSharingProps.state) && (
							<>
								<Separator />
								<ProductFeedbackSharingSection {...productFeedbackSharingProps} />
							</>
						)}

					{showWeeklyDigest && (
						<>
							<Separator />
							<WeeklyDigestSection {...weeklyDigestProps} />
						</>
					)}

					{hasEmailPreferences(emailPreferencesProps.state) && (
						<>
							<Separator />
							<EmailPreferencesSection {...emailPreferencesProps} />
						</>
					)}

					{showSlackPreferencesSection && (
						<>
							<Separator />
							<SlackPreferencesSection {...slackRest} loading={slackLoading} />
						</>
					)}
				</div>

				{showResearchSection && (
					<>
						<Separator />
						<div id="research" className="scroll-mt-20">
							<ResearchParticipationSection {...researchRest} isLoading={researchLoading} />
						</div>
					</>
				)}

				<Separator />
				<div id="workspaces" className="scroll-mt-20">
					<LeaveWorkspaceSection {...leaveWorkspaceProps} />
				</div>

				<Separator />
				<div id="support-shares" className="scroll-mt-20">
					<SupportSharesSection {...supportSharesProps} />
				</div>

				<Separator />
				<div id="operator" className="scroll-mt-20">
					<OperatorStatementSection {...operatorStatementProps} />
				</div>

				<Separator />
				<div id="danger-zone" className="scroll-mt-20">
					<DangerZoneSection {...dangerZoneProps} />
				</div>
			</div>
		</PageLayout>
	);
}
