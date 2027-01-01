import { useQuery } from "@tanstack/react-query";
import { type RegisteredRouter, linkOptions, useNavigate } from "@tanstack/react-router";

import {
	listMyReviewsOptions,
	getOwnPracticeStandingsOptions,
	listPracticesOptions,
	listGitHubRepositoriesOptions,
	listToolsOptions,
	listWorkspaceGitLabProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { toolKey } from "@/areas/context/queries/work-address";
import { useDetailDestination } from "@/components/patterns/details/detail-destination";
import { CommandPalette } from "@/components/patterns/navigation/command-palette/CommandPalette";
import {
	type DataPage,
	type DataPageGroup,
	dataPages,
	memberSearchPage,
	type PalettePage,
	type PlaceDestination,
} from "@/components/patterns/navigation/command-palette/palette-pages";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { practiceFormLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { useCommands } from "@/hooks/use-commands";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";
import { byProvider } from "@/integrations/registry";
import { useCharacterKeyShortcutsOn } from "@/lib/character-key-shortcuts";
import type { Command } from "@/lib/commands/command-list";
import { recordRecentPage, useRecentPageIds } from "@/lib/commands/recent-pages";
import { formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { isPlainKeyShortcut } from "@/lib/keyboard-shortcuts";
import { useAuth } from "@/runtime/auth/AuthContext";

interface CommandPaletteContainerProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Opens the feedback composer, which the shell owns. */
	onSendFeedback: () => void;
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
	onSendFeedback,
	onShowKeyboardShortcuts,
	onAskHephaestus,
	canAskAboutPage,
}: CommandPaletteContainerProps) {
	const { commands: allCommands, run } = useCommands({
		onSendFeedback,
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

	// Read once the palette opens, through the same queries as the pages that list them, so a page
	// already visited answers from its cache.
	const path = { path: { workspaceSlug } };
	const { detailLink } = useDetailDestination(workspaceSlug);
	const showReviews =
		open && chromeWorkspace !== undefined && role !== undefined && practicesEnabled;
	const reviews = useQuery({
		...listMyReviewsOptions({ ...path, query: { size: 20 } }),
		enabled: showReviews,
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	const practices = useQuery({
		...getOwnPracticeStandingsOptions(path),
		enabled: showReviews,
	});
	const practiceSettings = useQuery({
		...listPracticesOptions(path),
		enabled: open && workspaceAdmin,
	});
	const {
		places,
		failed: unreadPlaces,
		loading: placesLoading,
	} = usePlaces(workspaceSlug, {
		open: open && chromeWorkspace !== undefined && role !== undefined,
	});
	const named =
		chromeWorkspace === undefined
			? []
			: dataPages({
					workspaceSlug,
					isAdmin: workspaceAdmin,
					practicesEnabled,
					places,
					practices: practices.data?.map(({ slug, name }) => ({
						name,
						level: practiceLevel(slug),
					})),
					practiceSettings: practiceSettings.data?.map(({ slug, currentVersion }) => ({
						name: currentVersion.name ?? slug,
						level: practiceFormLevel(slug),
					})),
				});
	const reviewLinks = new Map<string, ReturnType<typeof detailLink>>();
	if (showReviews && reviews.isSuccess && !reviews.isFetching) {
		for (const review of reviews.data.content) {
			if (!isAvailableReference(review.reference)) {
				continue;
			}
			const id = `review:${workspaceSlug}:${review.reviewId}`;
			const link = linkOptions({
				to: "/w/$workspaceSlug/reviews/$reviewId",
				params: { workspaceSlug, reviewId: review.reviewId },
			});
			reviewLinks.set(id, detailLink(link));
			named.push({
				kind: "data-page",
				group: "My reviews",
				id,
				label: `${refText(review.reference, "named")} · ${formatDateTime(review.createdAt)}`,
				keywords: ["review", review.reviewId],
				mark: <ItemReference to={review.reference} level="mark" interactive={false} />,
				link,
			});
		}
	}
	const failed: DataPageGroup[] = [
		...(reviews.isError ? (["My reviews"] as const) : []),
		...(practices.isError ? (["Practices"] as const) : []),
		...unreadPlaces,
		...(practiceSettings.isError ? (["Practice settings"] as const) : []),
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
			dataPagesLoading={
				placesLoading || [reviews, practices, practiceSettings].some((query) => query.isLoading)
			}
			dataPagesFailed={failed}
			searchPages={workspaceAdmin ? (query) => [memberSearchPage(workspaceSlug, query)] : undefined}
			recent={recent}
			onRun={runEntry}
			onAsk={answers ? onAskHephaestus : undefined}
			canAskAboutPage={canAskAboutPage}
		/>
	);
}

/** The repositories and projects that the reader can see, of the tools that the workspace shows them. */
function usePlaces(workspaceSlug: string, { open }: { open: boolean }) {
	const path = { path: { workspaceSlug } };
	// The palette is outside the workspace layout, so it reads the tools that the reader can see itself.
	const tools = useQuery({
		...listToolsOptions(path),
		enabled: open,
		gcTime: 0,
	});
	// The key of the tool that offers each filter of Work, for the tools in this list only.
	const filterTools = new Map(
		(tools.data ?? []).flatMap(({ key }) =>
			(byProvider.get(key)?.workFilters ?? []).map((filter) => [filter, toolKey(key)] as const),
		),
	);
	const repositories = useQuery({
		...listGitHubRepositoriesOptions(path),
		enabled: open && filterTools.has("repository"),
	});
	const projects = useQuery({
		...listWorkspaceGitLabProjectsOptions(path),
		enabled: open && filterTools.has("project"),
	});
	const places: PlaceDestination[] = [];
	const repositoryTool = filterTools.get("repository");
	if (repositoryTool !== undefined) {
		for (const { id, name, url } of repositories.data ?? []) {
			places.push({
				id,
				name: url === undefined ? name : new URL(url).pathname.slice(1),
				tool: repositoryTool,
				filter: "repository",
			});
		}
	}
	const projectTool = filterTools.get("project");
	if (projectTool !== undefined) {
		for (const { id, path: name } of projects.data ?? []) {
			places.push({ id, name, tool: projectTool, filter: "project" });
		}
	}
	const failed: DataPageGroup[] = [
		...(repositories.isError ? (["Repositories"] as const) : []),
		...(projects.isError ? (["Projects"] as const) : []),
	];
	return {
		places,
		failed,
		loading: [tools, repositories, projects].some((query) => query.isLoading),
	};
}
