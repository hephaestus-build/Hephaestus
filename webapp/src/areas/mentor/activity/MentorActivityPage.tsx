import { useState, type ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Textarea } from "@/components/ui/textarea";
import { formatDateTime } from "@/lib/dates";

export interface ActivityEntry {
	position: number;
	at: Date;
	title: string;
	detail?: string;
	run?: ReactNode;
	task?: { id: string; generation: number; conversation: string };
}
interface Props {
	entries: ActivityEntry[];
	more?: () => void;
	pending: boolean;
	error?: string;
	onSteer: (task: NonNullable<ActivityEntry["task"]>, instruction: string, cancel: boolean) => void;
	startTask?: ReactNode;
	automations: ReactNode;
	notes: ReactNode;
	tools: ReactNode;
	conversations: ReactNode;
}
export function MentorActivityPage({
	entries,
	more,
	pending,
	error,
	onSteer,
	startTask,
	automations,
	notes,
	tools,
	conversations,
}: Props) {
	const [selected, select] = useState<number>();
	const [text, write] = useState("");
	return (
		<PageLayout data-agent-hidden="">
			<PageHeader title="Mentor activity" />
			<Tabs defaultValue="activity">
				<TabsList aria-label="Mentor" variant="line">
					<TabsTrigger value="activity">Activity</TabsTrigger>
					<TabsTrigger value="conversations">Conversations</TabsTrigger>
					<TabsTrigger value="automations">Automations</TabsTrigger>
					<TabsTrigger value="notes">Notes</TabsTrigger>
					<TabsTrigger value="tools">Tools</TabsTrigger>
				</TabsList>
				<TabsContent value="activity">
					<div className="space-y-4 text-sm">
						{startTask}
						{error !== undefined && <p role="alert">{error}</p>}
						{pending && <p role="status">Updating activity…</p>}
						{!pending && error === undefined && entries.length === 0 && <p>No activity yet.</p>}
						{more && (
							<Button variant="outline" pending={pending} onClick={more}>
								More recent activity
							</Button>
						)}
						<ol className="divide-y">
							{entries.map(({ position, title, at, detail, task, run }) => (
								<li key={position} className="space-y-2 py-4 wrap-anywhere">
									<div className="flex flex-wrap justify-between gap-2">
										<strong>{title}</strong>
										<time className="text-muted-foreground" dateTime={at.toISOString()}>
											{formatDateTime(at)}
										</time>
									</div>
									{detail !== undefined && <p>{detail}</p>}
									{run}
									{task && (
										<div className="space-y-2">
											{selected === position ? (
												<>
													<Textarea
														aria-label="New instruction"
														maxLength={16_384}
														value={text}
														onChange={(event) => write(event.target.value)}
													/>
													<Button
														disabled={pending || text.trim() === ""}
														onClick={() => onSteer(task, text, false)}
													>
														Send instruction
													</Button>
													<Button variant="ghost" onClick={() => select(undefined)}>
														Cancel
													</Button>
												</>
											) : (
												<>
													<Button
														variant="outline"
														onClick={() => {
															write("");
															select(position);
														}}
													>
														Change instruction
													</Button>
													<Button
														disabled={pending}
														variant="ghost"
														onClick={() => onSteer(task, "Stop this task.", true)}
													>
														Stop task
													</Button>
												</>
											)}
										</div>
									)}
								</li>
							))}
						</ol>
					</div>
				</TabsContent>
				<TabsContent value="conversations">{conversations}</TabsContent>
				<TabsContent value="automations">{automations}</TabsContent>
				<TabsContent value="notes">{notes}</TabsContent>
				<TabsContent value="tools">{tools}</TabsContent>
			</Tabs>
		</PageLayout>
	);
}
