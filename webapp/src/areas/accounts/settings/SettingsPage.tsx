import {
	AppWindow,
	Boxes,
	Clock,
	Mail,
	Building2,
	CircleAlert,
	FlaskConical,
	KeyRound,
	Link2,
	MessagesSquare,
	Monitor,
	SlidersHorizontal,
	Sparkles,
	UsersRound,
} from "lucide-react";
import type { ReactNode } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { SlackIcon } from "@/components/icons/brand";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { Alert, AlertAction, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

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
import { TimeZoneSection, type TimeZoneSectionProps } from "./TimeZoneSection";

export interface SettingsPageProps {
	passkeys?: ReactNode;
	emailPreferencesProps: EmailPreferencesSectionProps;
	practiceFeedbackProps: PracticeFeedbackSectionProps;
	timeZoneProps: TimeZoneSectionProps;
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
	leaveWorkspaceProps: LeaveWorkspaceSectionProps;
	operatorStatementProps: OperatorStatementSectionProps;
	dangerZoneProps: DangerZoneSectionProps;
	settingsError?: boolean;
	onRetrySettings?: () => void;
}

/** List only the settings available to this account. */
export function SettingsPage({
	passkeys,
	emailPreferencesProps,
	practiceFeedbackProps,
	timeZoneProps,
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
	leaveWorkspaceProps,
	operatorStatementProps,
	dangerZoneProps,
	settingsError = false,
	onRetrySettings,
}: SettingsPageProps) {
	const sections = [
		{
			id: "connected-accounts",
			label: "Connected accounts",
			icon: <Link2 aria-hidden />,
			content: <LinkedAccountsSection {...linkedAccountsProps} />,
		},
		passkeys !== undefined && {
			id: "passkeys",
			label: "Passkeys",
			icon: <KeyRound aria-hidden />,
			content: passkeys,
		},
		{
			id: "sessions",
			label: "Active sessions",
			icon: <Monitor aria-hidden />,
			content: <SessionsSection {...sessionsProps} />,
		},
		{
			id: "preferences",
			label: settingsError ? "Preferences" : "Practice feedback",
			icon: <SlidersHorizontal aria-hidden />,
			content: settingsError ? (
				<Section size="lg" title="Preferences">
					<Alert variant="destructive">
						<CircleAlert aria-hidden />
						<AlertTitle>
							We could not load your practice feedback and time zone settings.
						</AlertTitle>
						{onRetrySettings && (
							<AlertAction>
								<Button variant="outline" size="sm" onClick={onRetrySettings}>
									Retry
								</Button>
							</AlertAction>
						)}
					</Alert>
				</Section>
			) : (
				<PracticeFeedbackSection {...practiceFeedbackProps} />
			),
		},
		!settingsError && {
			id: "time-zone",
			label: "Time zone",
			icon: <Clock aria-hidden />,
			content: <TimeZoneSection {...timeZoneProps} />,
		},
		{
			id: "ai-choice",
			label: "Your AI choice",
			icon: <Sparkles aria-hidden />,
			content: <AiChoiceSection {...aiChoiceProps} />,
		},
		browserAssistantProps && {
			id: "browser-assistant",
			label: "Browser assistant",
			icon: <AppWindow aria-hidden />,
			content: <BrowserAssistantSection {...browserAssistantProps} />,
		},
		{
			id: "public-activity",
			label: "Public activity pages",
			icon: <UsersRound aria-hidden />,
			content: <PublicActivitySection {...publicActivityProps} />,
		},
		productFeedbackSharingProps &&
			hasProductFeedbackSharing(productFeedbackSharingProps.state) && {
				id: "product-feedback",
				label: "Product feedback",
				icon: <MessagesSquare aria-hidden />,
				content: <ProductFeedbackSharingSection {...productFeedbackSharingProps} />,
			},
		hasEmailPreferences(emailPreferencesProps.state) && {
			id: "email",
			label: "Email notifications",
			icon: <Mail aria-hidden />,
			content: <EmailPreferencesSection {...emailPreferencesProps} />,
		},
		showSlackPreferencesSection && {
			id: "slack",
			label: "Slack",
			icon: <SlackIcon aria-hidden />,
			content: <SlackPreferencesSection {...slackPreferencesProps} />,
		},
		showResearchSection && {
			id: "research",
			label: "Research participation",
			icon: <FlaskConical aria-hidden />,
			content: <ResearchParticipationSection {...researchProps} />,
		},
		{
			id: "workspaces",
			label: "Workspaces",
			icon: <Boxes aria-hidden />,
			content: <LeaveWorkspaceSection {...leaveWorkspaceProps} />,
		},
		{
			id: "operator",
			label: "Who runs this server",
			icon: <Building2 aria-hidden />,
			content: <OperatorStatementSection {...operatorStatementProps} />,
		},
		{
			id: "danger-zone",
			label: "Danger zone",
			icon: <CircleAlert aria-hidden />,
			content: <DangerZoneSection {...dangerZoneProps} />,
		},
	].filter((section) => section !== undefined && section !== false);

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["user-settings"]} />
			<SettingsSections sections={sections} />
		</PageLayout>
	);
}
