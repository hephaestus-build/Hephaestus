import { ArrowRightIcon } from "lucide-react";

import { Button } from "@/components/ui/button";
import { DrawerFooter } from "@/components/ui/drawer";

export interface PracticeFocusFooterProps {
	/** What the other page shows of the same group or practice, in one sentence. */
	sentence: string;
	/** The button's words: where it goes. */
	label: string;
	/** The button's accessible name, which names the group or practice it goes to. */
	accessibleLabel: string;
	onSwitch: () => void;
	/**
	 * Where it stands: the foot of a drawer level, or the end of a page that has no level open (the
	 * workspace page's list of every group).
	 */
	placement?: "drawer" | "page";
}

/** Switch between your practice profile and the same group or practice across the workspace. */
export function PracticeFocusFooter({
	sentence,
	label,
	accessibleLabel,
	onSwitch,
	placement = "drawer",
}: PracticeFocusFooterProps) {
	const content = (
		<>
			<p className="text-sm text-muted-foreground">{sentence}</p>
			<Button
				variant="action"
				className="w-full sm:w-auto"
				aria-label={accessibleLabel}
				onClick={onSwitch}
			>
				{label}
				<ArrowRightIcon aria-hidden />
			</Button>
		</>
	);
	return placement === "drawer" ? (
		<DrawerFooter tone="band" className="sm:items-center sm:justify-between">
			{content}
		</DrawerFooter>
	) : (
		<div
			data-slot="page-focus-footer"
			className="flex flex-col gap-2 rounded-lg border bg-sidebar p-4 sm:flex-row sm:items-center sm:justify-between"
		>
			{content}
		</div>
	);
}

/** Keep the visible label first so a voice command can use it. */
export const focusSwitchName = (label: string, name: string | undefined): string =>
	name === undefined || name === "" ? label : `${label}: ${name}`;

/** The words of the footer on each page, in one place so both pages stay in step. */
export const FOCUS_FOOTER_COPY = {
	profileAllGroups: {
		sentence:
			"How the developers in this workspace split in every practice group. Nobody is named.",
		label: "See all groups across the workspace",
	},
	profileGroup: {
		sentence: "How the developers in this workspace split in this group. Nobody is named.",
		label: "See this group across the workspace",
	},
	profilePractice: {
		sentence: "How the developers in this workspace split on this practice. Nobody is named.",
		label: "See this practice across the workspace",
	},
	workspaceGroup: {
		sentence: "Your own standing, feedback and observations in this group.",
		label: "See your own standing",
	},
	workspaceAllGroups: {
		sentence: "Your own standing and feedback in every practice group.",
		label: "See your own standing",
	},
} as const;
