import { type RegisteredRouter, linkOptions, useNavigate } from "@tanstack/react-router";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useCharacterKeyShortcutsOn } from "@/app/shell/character-key-shortcuts";
import { CommandPalette } from "@/app/shell/command-palette/CommandPalette";
import {
	type DataPage,
	type DataPageGroup,
	dataPages,
	memberSearchPage,
	type PalettePage,
	PLACE_GROUPS,
} from "@/app/shell/command-palette/palette-pages";
import type { Command } from "@/app/shell/commands/command-list";
import { recordRecentPage, useRecentPageIds } from "@/app/shell/commands/recent-pages";
import { isPlainKeyShortcut } from "@/app/shell/keyboard-shortcuts";
import { useCommands } from "@/app/shell/use-commands";
import { useConversationAnswers } from "@/app/shell/use-conversation-in-navigation";
import { usePlaces } from "@/areas/context/items/hooks/use-places";
import { usePracticeNames } from "@/areas/learning/material/use-practice-names";
import { useLatestReviews } from "@/areas/reviews/checks/use-latest-reviews";
import { useOwnPracticeNames } from "@/areas/reviews/checks/use-own-practice-names";
import { useDetailDestination } from "@/components/patterns/details/detail-destination";
import { ItemReference } from "@/domain/items/ItemReference";
import { refText } from "@/domain/items/ladder";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { practiceFormLevel } from "@/domain/navigation/practice-setup-address";
import { formatDateTime } from "@/lib/dates";
import { useAuth } from "@/runtime/auth/AuthContext";

interface CommandPaletteContainerProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Opens the keyboard shortcuts sheet. */
	onShowKeyboardShortcuts: () => void;
	/** An empty question opens the conversation without changing the existing draft. */
	onAskHephaestus?: (draft: string) => void;
	canAskAboutPage: boolean;
}

/**
 * The palette with the commands of the signed-in person, and the pages that their workspace's data
 * names: their practices, the repositories and projects they can see, and for an admin each practice's settings and the members.
 */
export default function CommandPaletteContainer({
	open,
	onOpenChange,
	onShowKeyboardShortcuts,
	onAskHephaestus,
	canAskAboutPage,
}: CommandPaletteContainerProps) {
	const { commands: allCommands, run } = useCommands({
		onShowKeyboardShortcuts,
	});
	// A row names its shortcut, in its key cap and `aria-keyshortcuts`, only while the shortcut works.
	const characterKeysOn = useCharacterKeyShortcutsOn();
	const commands = characterKeysOn
		? allCommands
		: allCommands.map((command) =>
				command.shortcut && isPlainKeyShortcut(command.shortcut)
					? { ...command, shortcut: undefined }
					: command,
			);
	const navigate = useNavigate();
	const accountId = useAuth().getUserId() ?? undefined;
	const { chromeWorkspace, role, isAdmin } = useWorkspaceAccess();
	const answers = useConversationAnswers();
	const workspaceSlug = chromeWorkspace?.workspaceSlug ?? "";
	const practicesEnabled = chromeWorkspace?.practicesEnabled === true;
	const workspaceAdmin = chromeWorkspace !== undefined && isAdmin;

	const { detailLink } = useDetailDestination(workspaceSlug);
	// Read once the palette opens, through the same queries as the pages that list them, so a page
	// already visited answers from its cache.
	const readsAsMember = open && chromeWorkspace !== undefined && role !== undefined;
	const reviews = useLatestReviews(workspaceSlug, { enabled: readsAsMember && practicesEnabled });
	const practices = useOwnPracticeNames(workspaceSlug, {
		enabled: readsAsMember && practicesEnabled,
	});
	const practiceSettings = usePracticeNames(workspaceSlug, { enabled: open && workspaceAdmin });
	const places = usePlaces(workspaceSlug, { enabled: readsAsMember });
	const named =
		chromeWorkspace === undefined
			? []
			: dataPages({
					workspaceSlug,
					isAdmin: workspaceAdmin,
					practicesEnabled,
					places: places.places,
					practices: practices.practices.map(({ slug, name }) => ({
						name,
						level: practiceLevel(slug),
					})),
					practiceSettings: practiceSettings.practices.map(({ slug, name }) => ({
						name,
						level: practiceFormLevel(slug),
					})),
				});
	const reviewLinks = new Map<string, ReturnType<typeof detailLink>>();
	for (const { reviewId, reference, createdAt } of reviews.reviews) {
		const id = `review:${workspaceSlug}:${reviewId}`;
		const link = linkOptions({
			to: "/w/$workspaceSlug/reviews/$reviewId",
			params: { workspaceSlug, reviewId },
		});
		reviewLinks.set(id, detailLink(link));
		named.push({
			kind: "data-page",
			group: "My reviews",
			id,
			label: `${refText(reference, "named")} · ${formatDateTime(createdAt)}`,
			keywords: ["review", reviewId],
			mark: <ItemReference to={reference} level="mark" interactive={false} />,
			link,
		});
	}
	const failed: DataPageGroup[] = [
		...(reviews.failed ? (["My reviews"] as const) : []),
		...(practices.failed ? (["Practices"] as const) : []),
		...places.failed.map((filter) => PLACE_GROUPS[filter]),
		...(practiceSettings.failed ? (["Practice settings"] as const) : []),
	];

	// A page that the person can no longer open is in neither list, so its recent entry drops out.
	const pages = new Map<string, PalettePage>();
	for (const command of commands) {
		if (command.kind === "page") {
			pages.set(command.id, command);
		}
	}
	for (const page of named) {
		pages.set(page.id, page);
	}
	const recent = useRecentPageIds(accountId).flatMap((id) => pages.get(id) ?? []);

	const runEntry = (entry: Command | DataPage) => {
		if (accountId !== undefined && pages.has(entry.id)) {
			recordRecentPage(accountId, entry.id);
		}
		if (entry.kind === "data-page") {
			const review = reviewLinks.get(entry.id);
			if (review) {
				void navigate<RegisteredRouter, string, string, string, string>(review);
			} else {
				void navigate(entry.link);
			}
		} else {
			run(entry);
		}
	};

	return (
		<CommandPalette
			open={open}
			onOpenChange={onOpenChange}
			commands={commands}
			dataPages={named}
			dataPagesLoading={[reviews, practices, practiceSettings, places].some(
				({ loading }) => loading,
			)}
			dataPagesFailed={failed}
			searchPages={workspaceAdmin ? (query) => [memberSearchPage(workspaceSlug, query)] : undefined}
			recent={recent}
			onRun={runEntry}
			onAsk={answers ? onAskHephaestus : undefined}
			canAskAboutPage={canAskAboutPage}
		/>
	);
}
