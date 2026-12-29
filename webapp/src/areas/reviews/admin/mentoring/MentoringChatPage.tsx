import { BotIcon, LibraryIcon, MessageSquareIcon } from "lucide-react";
import type { ReactNode } from "react";

import { ReviewTabs } from "@/areas/reviews/admin/practice-reviews/ReviewTabs";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface ChatFact {
	state: PanelState<{ value: ReactNode }>;
	link: ReactNode;
}

interface MentoringChatPageProps {
	workspaceSlug: string;
	access: ChatFact;
	where: ChatFact;
	sources: ChatFact;
	runs?: ReactNode;
	usage?: ReactNode;
}

export function MentoringChatPage({
	workspaceSlug,
	access,
	where,
	sources,
	runs,
	usage,
}: MentoringChatPageProps) {
	const facts = [
		{
			...access,
			title: "Who can ask",
			icon: BotIcon,
			errorTitle: "We could not load chat availability",
		},
		{
			...where,
			title: "Where",
			icon: MessageSquareIcon,
			errorTitle: "We could not load where people can ask",
		},
		{
			...sources,
			title: "What it uses",
			icon: LibraryIcon,
			errorTitle: "We could not load chat sources",
		},
	];
	return (
		<PageLayout>
			<PageHeader
				title="Mentoring"
				tabs={<ReviewTabs workspaceSlug={workspaceSlug} entry="sent-feedback" />}
			/>
			{runs}
			<ItemGroup variant="outline" aria-label="Chat settings">
				{facts.map(({ state, link, title, icon: Icon, errorTitle }) => (
					<Item key={title} variant="row" role="listitem">
						<ItemMedia variant="icon">
							<Icon aria-hidden />
						</ItemMedia>
						<ItemContent>
							<ItemTitle>{title}</ItemTitle>
							{state.status === "loading" && <Skeleton className="h-5 w-36 max-w-full" />}
							{state.status === "error" && <QueryErrorAlert title={errorTitle} {...state} />}
							{state.status === "ready" && <ItemDescription>{state.value}</ItemDescription>}
						</ItemContent>
						<ItemActions>{link}</ItemActions>
					</Item>
				))}
			</ItemGroup>
			{usage}
		</PageLayout>
	);
}
