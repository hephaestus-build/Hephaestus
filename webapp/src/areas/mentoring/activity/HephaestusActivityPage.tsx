import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { formatDateTime } from "@/lib/dates";

export interface ActivityEntry {
	position: number;
	at: Date;
	title: string;
}
interface Props {
	entries: ActivityEntry[];
	more?: () => void;
	pending: boolean;
	error?: string;
	notes: ReactNode;
	tools: ReactNode;
	conversations: ReactNode;
}
export function HephaestusActivityPage({
	entries,
	more,
	pending,
	error,
	notes,
	tools,
	conversations,
}: Props) {
	return (
		<PageLayout data-agent-hidden="">
			<PageHeader title="Hephaestus activity" />
			<Tabs defaultValue="activity">
				<TabsList aria-label="Hephaestus" variant="line">
					<TabsTrigger value="activity">Activity</TabsTrigger>
					<TabsTrigger value="conversations">Conversations</TabsTrigger>
					<TabsTrigger value="notes">Notes</TabsTrigger>
					<TabsTrigger value="tools">Tools</TabsTrigger>
				</TabsList>
				<TabsContent value="activity">
					<div className="space-y-4 text-sm">
						{error !== undefined && <p role="alert">{error}</p>}
						{pending && <p role="status">Updating activity…</p>}
						{!pending && error === undefined && entries.length === 0 && <p>No activity yet.</p>}
						{more && (
							<Button variant="outline" pending={pending} onClick={more}>
								More recent activity
							</Button>
						)}
						<ol className="divide-y">
							{entries.map(({ position, title, at }) => (
								<li key={position} className="space-y-2 py-4 wrap-anywhere">
									<div className="flex flex-wrap justify-between gap-2">
										<strong>{title}</strong>
										<time className="text-muted-foreground" dateTime={at.toISOString()}>
											{formatDateTime(at)}
										</time>
									</div>
								</li>
							))}
						</ol>
					</div>
				</TabsContent>
				<TabsContent value="conversations">{conversations}</TabsContent>
				<TabsContent value="notes">{notes}</TabsContent>
				<TabsContent value="tools">{tools}</TabsContent>
			</Tabs>
		</PageLayout>
	);
}
