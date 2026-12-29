import {
	FlaskConical,
	History,
	LayoutDashboard,
	LibraryBig,
	type LucideIcon,
	MessageSquareText,
	Milestone,
	Target,
	Users,
} from "lucide-react";

import {
	AiIcon,
	ConnectionIcon,
	ConversationIcon,
	InstanceIcon,
	PracticeIcon,
	ReviewIcon,
	SettingsIcon,
	WorkIcon,
	WorkspaceIcon,
} from "@/components/icons/concept-icons";
import type { PageId } from "@/lib/navigation-labels";

/** A page keeps one icon in the sidebar, the account menu and Search. */
export const pageIcons: Partial<Record<PageId, LucideIcon>> = {
	"ask-hephaestus": ConversationIcon,
	activity: WorkIcon,
	"workspace-activity": WorkIcon,
	"my-reviews": WorkIcon,
	"practice-profile": PracticeIcon,
	"practices-across-the-workspace": PracticeIcon,
	teams: Users,
	"practice-reviews": ReviewIcon,
	"sent-feedback": Milestone,
	integrations: ConnectionIcon,
	"workspace-ai-models": AiIcon,
	"workspace-settings": SettingsIcon,
	"instance-overview": LayoutDashboard,
	"instance-administration": InstanceIcon,
	"instance-workspaces": WorkspaceIcon,
	users: Users,
	"practice-catalog": LibraryBig,
	"instance-ai-models": AiIcon,
	reports: MessageSquareText,
	"instance-settings": SettingsIcon,
	"research-datasets": FlaskConical,
	"user-settings": SettingsIcon,
	"personal-goal": Target,
	"your-mentoring-plans": Milestone,
	"feedback-history": History,
	"ai-choice": AiIcon,
};
