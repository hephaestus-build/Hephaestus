import type { ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";

export interface HephaestusActivityPageProps {
	/** The way back to the conversation that the page belongs to. */
	back: ReactNode;
	/** `ActivityLog`. */
	activity: ReactNode;
	/** `ConversationList`. */
	conversations: ReactNode;
	/** `PersonalNotes`. */
	notes: ReactNode;
	/** `ConnectedTools`. */
	tools: ReactNode;
	/** The reader opened Notes. The notes stay in the page behind another tab, so they are read again here. */
	onNotesOpen?: () => void;
}

/** What Hephaestus did in the reader's private conversation, and what it keeps for later answers. */
export function HephaestusActivityPage({
	back,
	activity,
	conversations,
	notes,
	tools,
	onNotesOpen,
}: HephaestusActivityPageProps) {
	return (
		<PageLayout data-agent-hidden="">
			<PageHeader
				back={back}
				title="Hephaestus activity"
				description="What Hephaestus did in your private conversation, and what it keeps for later answers."
			/>
			<Tabs<string>
				defaultValue="activity"
				onValueChange={(tab) => {
					if (tab === "notes") {
						onNotesOpen?.();
					}
				}}
			>
				<TabsList aria-label="Hephaestus activity" variant="line">
					<TabsTrigger value="activity">Activity</TabsTrigger>
					<TabsTrigger value="conversations">Conversations</TabsTrigger>
					<TabsTrigger value="notes">Notes</TabsTrigger>
					<TabsTrigger value="tools">Tools</TabsTrigger>
				</TabsList>
				<TabsContent value="activity">{activity}</TabsContent>
				<TabsContent value="conversations">{conversations}</TabsContent>
				{/* Stays in the page behind another tab, so that a note the reader is writing is still there on return. */}
				<TabsContent value="notes" keepMounted>
					{notes}
				</TabsContent>
				<TabsContent value="tools">{tools}</TabsContent>
			</Tabs>
		</PageLayout>
	);
}
