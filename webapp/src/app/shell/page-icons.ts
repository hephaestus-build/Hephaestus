import { FlaskConical, History, LayoutDashboard, type LucideIcon, Users } from "lucide-react";

import {
	AiIcon,
	ConnectionIcon,
	InstanceIcon,
	LearningIcon,
	MentoringIcon,
	PracticeIcon,
	ReviewIcon,
	SettingsIcon,
	WorkIcon,
	WorkspaceIcon,
} from "@/components/icons/concept-icons";
import type { PageId } from "@/domain/navigation/navigation-labels";

/** A page keeps one icon in the sidebar, the account menu and Search. */
export const pageIcons: Partial<Record<PageId, LucideIcon>> = {
	"ask-hephaestus": MentoringIcon,
	"your-feedback": MentoringIcon,
	"personal-goal": MentoringIcon,
	"your-programs": MentoringIcon,
	activity: WorkIcon,
	"workspace-activity": WorkIcon,
	"my-reviews": WorkIcon,
	"practice-profile": PracticeIcon,
	"practices-across-the-workspace": PracticeIcon,
	"learning-outcomes": LearningIcon,
	"learning-activities": LearningIcon,
	"learning-resources": LearningIcon,
	teams: Users,
	"practice-reviews": LayoutDashboard,
	"all-reviews": ReviewIcon,
	runs: History,
	workflows: FlaskConical,
	integrations: ConnectionIcon,
	"workspace-ai-models": AiIcon,
	"workspace-settings": SettingsIcon,
	"instance-overview": LayoutDashboard,
	"instance-administration": InstanceIcon,
	"instance-workspaces": WorkspaceIcon,
	users: Users,
	"instance-learning-catalog": LearningIcon,
	"instance-ai-models": AiIcon,
	"instance-settings": SettingsIcon,
	"user-settings": SettingsIcon,
	"ai-choice": AiIcon,
	"workspace-ai-choice": AiIcon,
};
