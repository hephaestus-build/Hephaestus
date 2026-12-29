import { ArrowLeft, FlaskConical, History, LayoutDashboard, Users, Workflow } from "lucide-react";
import { createContext, use, type ReactNode } from "react";
import type { WorkspaceListItem } from "@/api/types.gen";
import {
	AiIcon,
	ConnectionIcon,
	MentoringIcon,
	PracticeIcon,
	SettingsIcon,
	WorkIcon,
} from "@/components/icons/concept-icons";
import { InlineLink } from "@/components/ui/inline-link";
import { daysBefore } from "@/stories/story-clock";

export const members = [
	["Mentoring", MentoringIcon],
	["Work", WorkIcon],
	["Practices", PracticeIcon],
	["People", Users],
] as const;
export const administration = [
	["Overview", LayoutDashboard],
	["Runs", History],
	["Workflows", Workflow],
	["Calibration", FlaskConical],
	["Integrations", ConnectionIcon],
	["AI models", AiIcon],
	["Settings", SettingsIcon],
] as const;
export const reviewQuote = "Retry the import when the connection drops.";
export const practices = ["Explain the change", "Name the risk", "Describe tests"];
export const spaces = ["Atlas", "Studio", "Harbor"].map(
	(displayName, index) =>
		({
			displayName,
			workspaceSlug: displayName.toLowerCase(),
			workspaceAddress: `https://example.org/w/${displayName.toLowerCase()}`,
			id: index + 1,
			status: "ACTIVE",
			providerType: "GITHUB",
			createdAt: daysBefore(40),
			practicesEnabled: true,
			publishesPublicActivity: false,
			onlyOwner: false,
			linkHosts: [],
		}) satisfies WorkspaceListItem,
);
export type Outcome = "Sent" | "Withheld" | "Failed";
export type Page =
	| (typeof members)[number][0]
	| (typeof administration)[number][0]
	| "Activity"
	| "Search"
	| "No workspace"
	| "Create workspace"
	| "Account settings"
	| "Profile"
	| "Help"
	| "Send feedback"
	| "Sign out"
	| "Ask Hephaestus"
	| "Introduction"
	| "Workspace setup"
	| "Goal"
	| "Review result"
	| "Reviews"
	| "Guide"
	| "Sam Vale"
	| "Manage access"
	| "GitHub"
	| "GitLab"
	| "Filtered work"
	| "Waiting"
	| "History"
	| "Delivery actions"
	| "Review run"
	| "Saved results"
	| "Mentor turn"
	| "Delivery"
	| "Private turn"
	| "Test run"
	| "Active test"
	| "Active turn"
	| "Held"
	| "Cancelled"
	| "Failure details"
	| "Saved cases"
	| "Save as test case"
	| "Versions"
	| "Used by"
	| "Comparison"
	| "Attempt"
	| "Test plan"
	| "Practice setup"
	| "Workflow version"
	| "Activate"
	| "Production runs"
	| "Production review"
	| "Source"
	| "Records";

export interface Visit {
	page: Page;
	selection?: string;
	records?: string[];
}
export interface Scenario {
	start: Page;
	reader?: "member" | "admin";
	workspaces?: "one" | "several" | "none";
	integrated?: boolean;
	compareNames?: boolean;
	outcome?: Outcome;
	firstDay?: boolean;
	native?: boolean;
	phone?: boolean;
}
export interface Journey {
	go: (page: Page, selection?: string, records?: string[]) => void;
	back: () => void;
	previous?: Page;
	admin: boolean;
	native: boolean;
	workspace: string;
	integrated: boolean;
	runName: string;
	outcome: Outcome;
	production?: string;
	finished: boolean;
	testCancelled: boolean;
	cancelTest: () => void;
	finish: () => void;
}
export const Destination = createContext<Journey | null>(null);
export function useJourney() {
	const journey = use(Destination);
	if (!journey) {
		throw new Error("Open this page in the navigation story.");
	}
	return journey;
}
export function Jump({
	to,
	selection,
	records,
	children,
}: {
	to: Page;
	selection?: string;
	records?: string[];
	children: ReactNode;
}) {
	const { go } = useJourney();
	return (
		<InlineLink
			tone="prose"
			href={`#${encodeURIComponent(to)}`}
			onClick={(event) => {
				event.preventDefault();
				go(to, selection, records);
			}}
		>
			{children}
		</InlineLink>
	);
}
export function Back() {
	const { previous, back, integrated, runName } = useJourney();
	const name = previous === "Runs" ? runName : previous;
	return previous ? (
		<InlineLink size="sm" tone="action" onClick={back}>
			<ArrowLeft aria-hidden className="size-4" />
			Back to {previous === "Calibration" && integrated ? "Tests" : name}
		</InlineLink>
	) : null;
}
